package com.inghubs.ticketing.security;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {

    private final JwtTokenValidator validator = mock(JwtTokenValidator.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(validator);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatesValidBearerToken() throws Exception {
        UserPrincipal principal = new UserPrincipal(UUID.randomUUID(), "a@b.com", "CUSTOMER");
        when(validator.parseAccessToken("good")).thenReturn(principal);

        Authentication authentication = filterAndCaptureAuthentication("Bearer good");

        assertThat(authentication).isNotNull();
        assertThat(authentication.getPrincipal()).isEqualTo(principal);
        assertThat(authentication.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_CUSTOMER");
    }

    @Test
    void leavesRequestAnonymousWhenTokenIsInvalid() throws Exception {
        when(validator.parseAccessToken("bad")).thenThrow(new JwtException("invalid"));

        assertThat(filterAndCaptureAuthentication("Bearer bad")).isNull();
    }

    @Test
    void ignoresNonBearerAuthorization() throws Exception {
        assertThat(filterAndCaptureAuthentication("Basic dXNlcjpwYXNz")).isNull();
        verifyNoInteractions(validator);
    }

    /** Runs the filter and returns the authentication visible to the next element of the chain. */
    private Authentication filterAndCaptureAuthentication(String authorizationHeader) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/events");
        request.addHeader("Authorization", authorizationHeader);
        AtomicReference<Authentication> seenByChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> seenByChain.set(SecurityContextHolder.getContext().getAuthentication());

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        return seenByChain.get();
    }
}
