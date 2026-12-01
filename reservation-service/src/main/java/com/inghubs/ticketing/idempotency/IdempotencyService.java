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
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Idempotent execution keyed by {@code (Idempotency-Key, scope)}. See ADR-004.
 * <ol>
 *   <li>The key is claimed (IN_PROGRESS) in its own committed transaction. The unique
 *       constraint makes exactly one of several concurrent duplicates win.</li>
 *   <li>The action runs. On success the response is stored (COMPLETED) and later
 *       duplicates receive the same response without running the action again.</li>
 *   <li>On failure the claim is released, because nothing was committed, so the client
 *       may safely retry with the same key.</li>
 * </ol>
 * Reusing a key with a different payload is rejected with 409. Expired keys are reclaimed.
 */
@Service
public class IdempotencyService {

    static final int MAX_KEY_LENGTH = 128;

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

    public <T> T executeIdempotent(String key, String scope, Object requestPayload,
                                   Class<T> responseType, Supplier<T> action) {
        validateKey(key);
        String requestHash = sha256(objectMapper.writeValueAsString(requestPayload));

        Optional<IdempotencyKey> existing = repository.findByKeyAndEndpoint(key, scope);
        if (existing.isPresent()) {
            if (!existing.get().isExpired()) {
                return replay(existing.get(), requestHash, responseType);
            }
            requiresNewTx.executeWithoutResult(status -> repository.deleteById(existing.get().getId()));
        }

        IdempotencyKey claim;
        try {
            claim = requiresNewTx.execute(status -> repository.saveAndFlush(new IdempotencyKey(
                    key, scope, requestHash, Instant.now().plus(ttlHours, ChronoUnit.HOURS))));
        } catch (DataIntegrityViolationException ex) {
            IdempotencyKey winner = repository.findByKeyAndEndpoint(key, scope)
                    .orElseThrow(() -> new BusinessConflictException("Concurrent duplicate request in progress."));
            return replay(winner, requestHash, responseType);
        }

        T result;
        try {
            result = action.get();
        } catch (RuntimeException ex) {
            requiresNewTx.executeWithoutResult(status -> repository.deleteById(claim.getId()));
            throw ex;
        }

        String responseJson = objectMapper.writeValueAsString(result);
        requiresNewTx.executeWithoutResult(status -> {
            IdempotencyKey managed = repository.findById(claim.getId()).orElseThrow();
            managed.complete(sha256(responseJson), responseJson, 201);
        });
        return result;
    }

    private <T> T replay(IdempotencyKey existing, String incomingRequestHash, Class<T> responseType) {
        if (!existing.getRequestHash().equals(incomingRequestHash)) {
            throw new BusinessConflictException("Idempotency-Key was already used with a different request payload.");
        }
        if (existing.getStatus() != IdempotencyKey.Status.COMPLETED) {
            throw new BusinessConflictException("A request with this Idempotency-Key is currently in progress.");
        }
        return objectMapper.readValue(existing.getResponseBody(), responseType);
    }

    private static void validateKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required.");
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("Idempotency-Key must be at most " + MAX_KEY_LENGTH + " characters.");
        }
    }

    private static String sha256(String input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
