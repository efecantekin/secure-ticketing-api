package com.inghubs.ticketing.ratelimit;

import com.inghubs.ticketing.common.ErrorResponseWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitFilterTest {

    private static final String LOGIN = "/api/auth/login";
    private static final String CLIENT_A = "10.0.0.1";
    private static final String CLIENT_B = "10.0.0.2";

    private final AtomicLong clock = new AtomicLong();
    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        filter = new RateLimitFilter(new ErrorResponseWriter(JsonMapper.builder().build()), 2, 5, clock::get);
    }

    @Test
    void authRoutesUseStrictLimitAndAnswer429WithRetryAfter() throws Exception {
        assertThat(perform("POST", LOGIN, CLIENT_A, null).getStatus()).isEqualTo(200);
        assertThat(perform("POST", LOGIN, CLIENT_A, null).getStatus()).isEqualTo(200);

        MockHttpServletResponse rejected = perform("POST", LOGIN, CLIENT_A, null);

        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getHeader("Retry-After")).isEqualTo("30");
        assertThat(rejected.getHeader("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(rejected.getContentAsString()).contains("\"status\":429", "Rate limit exceeded");
    }

    @Test
    void limitsAreTrackedPerClient() throws Exception {
        exhaustAuthBucket(CLIENT_A, null);

        assertThat(perform("POST", LOGIN, CLIENT_A, null).getStatus()).isEqualTo(429);
        assertThat(perform("POST", LOGIN, CLIENT_B, null).getStatus()).isEqualTo(200);
    }

    @Test
    void authAndGeneralApiBucketsAreIndependent() throws Exception {
        exhaustAuthBucket(CLIENT_A, null);

        MockHttpServletResponse apiResponse = perform("GET", "/api/events", CLIENT_A, null);

        assertThat(apiResponse.getStatus()).isEqualTo(200);
        assertThat(apiResponse.getHeader("X-RateLimit-Limit")).isEqualTo("5");
        assertThat(apiResponse.getHeader("X-RateLimit-Remaining")).isEqualTo("4");
    }

    @Test
    void tokensAreRestoredAfterTheWindowPasses() throws Exception {
        exhaustAuthBucket(CLIENT_A, null);
        assertThat(perform("POST", LOGIN, CLIENT_A, null).getStatus()).isEqualTo(429);

        clock.addAndGet(60_000_000_000L);

        assertThat(perform("POST", LOGIN, CLIENT_A, null).getStatus()).isEqualTo(200);
    }

    @Test
    void nonApiPathsAreNotLimited() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(perform("GET", "/actuator/health", CLIENT_A, null).getStatus()).isEqualTo(200);
        }
    }

    @Test
    void usesForwardedForHeaderSetByGateway() throws Exception {
        exhaustAuthBucket(CLIENT_A, "203.0.113.7");

        assertThat(perform("POST", LOGIN, CLIENT_A, "203.0.113.7").getStatus()).isEqualTo(429);
        assertThat(perform("POST", LOGIN, CLIENT_A, "203.0.113.8").getStatus()).isEqualTo(200);
    }

    private void exhaustAuthBucket(String remoteAddr, String forwardedFor) throws Exception {
        perform("POST", LOGIN, remoteAddr, forwardedFor);
        perform("POST", LOGIN, remoteAddr, forwardedFor);
    }

    private MockHttpServletResponse perform(String method, String uri, String remoteAddr, String forwardedFor)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRemoteAddr(remoteAddr);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
