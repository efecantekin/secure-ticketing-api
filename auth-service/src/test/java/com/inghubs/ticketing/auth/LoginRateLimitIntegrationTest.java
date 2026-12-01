package com.inghubs.ticketing.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Brute-force protection: after the configured number of attempts, login answers 429. */
@SpringBootTest(properties = "app.rate-limit.auth-requests-per-minute=3")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LoginRateLimitIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void loginIsThrottledPerClientIp() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(wrongLogin("198.51.100.1")).andExpect(status().isUnauthorized());
        }

        mockMvc.perform(wrongLogin("198.51.100.1"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.status").value(429));

        mockMvc.perform(wrongLogin("198.51.100.2")).andExpect(status().isUnauthorized());
    }

    private static MockHttpServletRequestBuilder wrongLogin(String clientIp) {
        return post("/api/auth/login")
                .with(request -> {
                    request.setRemoteAddr(clientIp);
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"customer@inghubs.com\", \"password\": \"wrong-password\"}");
    }
}
