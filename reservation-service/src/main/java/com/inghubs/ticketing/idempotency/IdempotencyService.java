package com.inghubs.ticketing.idempotency;

import com.inghubs.ticketing.common.BusinessConflictException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Supplier;

@Service
public class IdempotencyService {

    private final IdempotencyKeyRepository repository;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate requiresNewTx;
    private final long ttlHours;

    public IdempotencyService(IdempotencyKeyRepository repository,
                              ObjectMapper objectMapper,
                              PlatformTransactionManager txManager,
                              @Value("${app.idempotency.ttl-hours:24}") long ttlHours) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.requiresNewTx = new TransactionTemplate(txManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.ttlHours = ttlHours;
    }

    public <T> T executeIdempotent(String key, String endpoint, Object requestPayload, Class<T> responseType, Supplier<T> action) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required.");
        }

        String requestHash = sha256(serialize(requestPayload));

        Optional<IdempotencyKey> existing = repository.findByKeyAndEndpoint(key, endpoint);
        if (existing.isPresent()) {
            return handleExistingRecord(existing.get(), requestHash, responseType);
        }

        IdempotencyKey record;
        try {
            record = requiresNewTx.execute(status -> {
                IdempotencyKey newKey = new IdempotencyKey(
                        key, endpoint, requestHash, Instant.now().plus(ttlHours, ChronoUnit.HOURS));
                return repository.saveAndFlush(newKey);
            });
        } catch (DataIntegrityViolationException ex) {
            IdempotencyKey concurrent = repository.findByKeyAndEndpoint(key, endpoint)
                    .orElseThrow(() -> new BusinessConflictException("Concurrent duplicate request in progress."));
            return handleExistingRecord(concurrent, requestHash, responseType);
        }

        try {
            T result = action.get();
            String responseJson = serialize(result);
            String responseHash = sha256(responseJson);

            requiresNewTx.executeWithoutResult(status -> {
                IdempotencyKey managed = repository.findById(record.getId()).orElseThrow();
                managed.complete(responseHash, responseJson, 201);
                repository.save(managed);
            });
            return result;
        } catch (RuntimeException ex) {
            requiresNewTx.executeWithoutResult(status -> {
                IdempotencyKey managed = repository.findById(record.getId()).orElseThrow();
                managed.fail();
                repository.save(managed);
            });
            throw ex;
        }
    }

    private <T> T handleExistingRecord(IdempotencyKey existing, String incomingRequestHash, Class<T> responseType) {
        if (!existing.getRequestHash().equals(incomingRequestHash)) {
            throw new BusinessConflictException("Idempotency-Key was already used with a different request payload.");
        }
        if (existing.getStatus() == IdempotencyKey.Status.IN_PROGRESS) {
            throw new BusinessConflictException("A request with this Idempotency-Key is currently in progress.");
        }
        if (existing.getStatus() == IdempotencyKey.Status.FAILED || existing.isExpired()) {
            throw new BusinessConflictException("Previous request with this Idempotency-Key failed or expired. Use a new key.");
        }
        return deserialize(existing.getResponseBody(), responseType);
    }

    private String serialize(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("Serialization error in idempotency layer", e);
        }
    }

    private <T> T deserialize(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            throw new IllegalStateException("Deserialization error in idempotency layer", e);
        }
    }

    private String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 calculation failed", e);
        }
    }
}