package com.inghubs.ticketing.idempotency;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "idempotency_keys", uniqueConstraints = {
    @UniqueConstraint(name = "uk_idempotency_key_endpoint", columnNames = {"idempotency_key", "endpoint"})
})
public class IdempotencyKey {

    public enum Status {
        IN_PROGRESS,
        COMPLETED,
        FAILED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String key;

    @Column(nullable = false, length = 200)
    private String endpoint;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "response_hash", length = 64)
    private String responseHash;

    @Column(name = "response_body", columnDefinition = "TEXT")
    private String responseBody;

    @Column(name = "http_status")
    private Integer httpStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant ttl;

    protected IdempotencyKey() {}

    public IdempotencyKey(String key, String endpoint, String requestHash, Instant ttl) {
        this.key = key;
        this.endpoint = endpoint;
        this.requestHash = requestHash;
        this.status = Status.IN_PROGRESS;
        this.createdAt = Instant.now();
        this.ttl = ttl;
    }

    public void complete(String responseHash, String responseBody, int httpStatus) {
        this.responseHash = responseHash;
        this.responseBody = responseBody;
        this.httpStatus = httpStatus;
        this.status = Status.COMPLETED;
    }

    public void fail() {
        this.status = Status.FAILED;
    }

    public boolean isExpired() {
        return Instant.now().isAfter(ttl);
    }

    public UUID getId() { return id; }
    public String getKey() { return key; }
    public String getEndpoint() { return endpoint; }
    public String getRequestHash() { return requestHash; }
    public String getResponseHash() { return responseHash; }
    public String getResponseBody() { return responseBody; }
    public Integer getHttpStatus() { return httpStatus; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getTtl() { return ttl; }
}