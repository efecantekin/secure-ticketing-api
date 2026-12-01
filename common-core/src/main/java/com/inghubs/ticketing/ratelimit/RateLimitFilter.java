package com.inghubs.ticketing.ratelimit;

import com.inghubs.ticketing.common.ClientIpResolver;
import com.inghubs.ticketing.common.ErrorResponseWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Per-client rate limiting for {@code /api/**}, applied before Spring Security so that
 * rejected requests cost as little as possible.
 * <ul>
 *   <li>{@code /api/auth/**}: strict limit, protects login/register against brute force</li>
 *   <li>other {@code /api/**} routes: general limit</li>
 * </ul>
 * Buckets live in memory per instance. With several replicas, move them to Redis
 * (for example Bucket4j with a Redis backend); see ADR-005.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@ConditionalOnProperty(prefix = "app.rate-limit", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RateLimitFilter extends OncePerRequestFilter {

    static final String AUTH_PATH_PREFIX = "/api/auth/";
    private static final String API_PATH_PREFIX = "/api/";
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int MAX_TRACKED_CLIENTS = 10_000;

    private final Map<String, TokenBucket> buckets = new ConcurrentHashMap<>();
    private final ErrorResponseWriter errorResponseWriter;
    private final int authRequestsPerMinute;
    private final int apiRequestsPerMinute;
    private final LongSupplier clock;

    @Autowired
    public RateLimitFilter(ErrorResponseWriter errorResponseWriter,
                           @Value("${app.rate-limit.auth-requests-per-minute:20}") int authRequestsPerMinute,
                           @Value("${app.rate-limit.api-requests-per-minute:300}") int apiRequestsPerMinute) {
        this(errorResponseWriter, authRequestsPerMinute, apiRequestsPerMinute, System::nanoTime);
    }

    RateLimitFilter(ErrorResponseWriter errorResponseWriter, int authRequestsPerMinute,
                    int apiRequestsPerMinute, LongSupplier clock) {
        this.errorResponseWriter = errorResponseWriter;
        this.authRequestsPerMinute = authRequestsPerMinute;
        this.apiRequestsPerMinute = apiRequestsPerMinute;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(API_PATH_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        boolean authRoute = request.getRequestURI().startsWith(AUTH_PATH_PREFIX);
        int limit = authRoute ? authRequestsPerMinute : apiRequestsPerMinute;
        String key = (authRoute ? "auth:" : "api:") + ClientIpResolver.resolve(request);
        long now = clock.getAsLong();

        evictIdleBucketsIfNeeded(now);
        TokenBucket bucket = buckets.computeIfAbsent(key, k -> new TokenBucket(limit, WINDOW, now));

        if (!bucket.tryConsume(now)) {
            response.setHeader("Retry-After", String.valueOf(bucket.secondsUntilNextToken(now)));
            response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
            response.setHeader("X-RateLimit-Remaining", "0");
            errorResponseWriter.write(request, response, HttpStatus.TOO_MANY_REQUESTS,
                    "Rate limit exceeded. Please retry later.");
            return;
        }

        response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(bucket.remainingTokens(now)));
        filterChain.doFilter(request, response);
    }

    /** Bounds memory: once many clients are tracked, drop buckets that have fully refilled. */
    private void evictIdleBucketsIfNeeded(long now) {
        if (buckets.size() >= MAX_TRACKED_CLIENTS) {
            buckets.values().removeIf(bucket -> bucket.isFull(now));
        }
    }
}
