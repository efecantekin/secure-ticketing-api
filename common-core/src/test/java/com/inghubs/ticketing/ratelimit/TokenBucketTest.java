package com.inghubs.ticketing.ratelimit;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokenBucketTest {

    private static final long ONE_SECOND = 1_000_000_000L;

    @Test
    void allowsBurstUpToCapacityThenRejects() {
        TokenBucket bucket = new TokenBucket(3, Duration.ofMinutes(1), 0);

        assertThat(bucket.tryConsume(0)).isTrue();
        assertThat(bucket.tryConsume(0)).isTrue();
        assertThat(bucket.tryConsume(0)).isTrue();
        assertThat(bucket.tryConsume(0)).isFalse();
    }

    @Test
    void refillsProportionallyToElapsedTime() {
        TokenBucket bucket = new TokenBucket(60, Duration.ofMinutes(1), 0);
        for (int i = 0; i < 60; i++) {
            bucket.tryConsume(0);
        }
        assertThat(bucket.tryConsume(0)).isFalse();

        // 60 tokens per minute means one token per second.
        assertThat(bucket.tryConsume(ONE_SECOND)).isTrue();
        assertThat(bucket.tryConsume(ONE_SECOND)).isFalse();
    }

    @Test
    void neverRefillsAboveCapacity() {
        TokenBucket bucket = new TokenBucket(2, Duration.ofMinutes(1), 0);

        assertThat(bucket.remainingTokens(3600 * ONE_SECOND)).isEqualTo(2);
        assertThat(bucket.isFull(3600 * ONE_SECOND)).isTrue();
    }

    @Test
    void reportsWaitTimeUntilNextToken() {
        TokenBucket bucket = new TokenBucket(1, Duration.ofMinutes(1), 0);
        bucket.tryConsume(0);

        assertThat(bucket.secondsUntilNextToken(0)).isEqualTo(60);
        assertThat(bucket.secondsUntilNextToken(30 * ONE_SECOND)).isEqualTo(30);
        assertThat(bucket.secondsUntilNextToken(60 * ONE_SECOND)).isZero();
    }

    @Test
    void rejectsNonPositiveCapacity() {
        Duration window = Duration.ofMinutes(1);
        assertThatThrownBy(() -> new TokenBucket(0, window, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
