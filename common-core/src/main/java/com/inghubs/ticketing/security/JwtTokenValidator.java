package com.inghubs.ticketing.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Collection;
import java.util.UUID;

/**
 * Validates access tokens issued by auth-service. Every service shares the same HMAC secret
 * ({@code security.jwt.secret}, Base64), so tokens are verified locally without a network call.
 */
@Component
public class JwtTokenValidator {

    private final SecretKey signingKey;

    public JwtTokenValidator(@Value("${security.jwt.secret}") String base64Secret) {
        this.signingKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(base64Secret));
    }

    /**
     * Parses a token and returns its principal. Only {@code ACCESS} tokens are accepted;
     * a refresh token presented as a bearer token is rejected.
     *
     * @throws JwtException if the signature, expiry, token type or claims are invalid
     */
    public UserPrincipal parseAccessToken(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();

        String tokenType = claims.get(JwtClaimNames.TOKEN_TYPE, String.class);
        if (!JwtClaimNames.ACCESS_TOKEN.equals(tokenType)) {
            throw new JwtException("Only access tokens can be used for API authentication.");
        }

        UUID userId = UUID.fromString(claims.getSubject());
        String email = claims.get(JwtClaimNames.EMAIL, String.class);
        return new UserPrincipal(userId, email, extractRole(claims));
    }

    private String extractRole(Claims claims) {
        Object rolesClaim = claims.get(JwtClaimNames.ROLES);
        if (rolesClaim instanceof Collection<?> roles && !roles.isEmpty()) {
            return String.valueOf(roles.iterator().next());
        }
        throw new JwtException("Access token does not carry a role.");
    }
}
