package com.inghubs.ticketing.ratelimit;

import java.time.Duration;

/**
 * Thread-safe token bucket: holds up to {@code capacity} tokens and refills continuously
 * at {@code capacity} tokens per {@code period}. Time is passed in explicitly (nanoseconds)
 * so the bucket is deterministic in tests.
 */
final class TokenBucket {

    private final long capacity;
    private final double tokensPerNano;
    private double availableTokens;
    private long lastRefillNanos;

    TokenBucket(long capacity, Duration period, long nowNanos) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.tokensPerNano = (double) capacity / period.toNanos();
        this.availableTokens = capacity;
        this.lastRefillNanos = nowNanos;
    }

    synchronized boolean tryConsume(long nowNanos) {
        refill(nowNanos);
        if (availableTokens >= 1) {
            availableTokens -= 1;
            return true;
        }
        return false;
    }

    /** Seconds until at least one token is available (0 if a token is available now). */
    synchronized long secondsUntilNextToken(long nowNanos) {
        refill(nowNanos);
        if (availableTokens >= 1) {
            return 0;
        }
        double missingNanos = (1 - availableTokens) / tokensPerNano;
        return Math.max(1, (long) Math.ceil(missingNanos / 1_000_000_000d));
    }

    synchronized long remainingTokens(long nowNanos) {
        refill(nowNanos);
        return (long) availableTokens;
    }

    synchronized boolean isFull(long nowNanos) {
        refill(nowNanos);
        return availableTokens >= capacity;
    }

    private void refill(long nowNanos) {
        long elapsed = nowNanos - lastRefillNanos;
        if (elapsed > 0) {
            availableTokens = Math.min(capacity, availableTokens + elapsed * tokensPerNano);
            lastRefillNanos = nowNanos;
        }
    }
}
