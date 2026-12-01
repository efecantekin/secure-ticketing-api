package com.inghubs.ticketing.event;

import com.inghubs.ticketing.security.JwtClaimNames;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/** Mints tokens exactly as auth-service does, signed with the test secret. */
final class TestTokens {

    static final String SECRET = "404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970";

    private TestTokens() {}

    static String bearer(UUID userId, String role) {
        return "Bearer " + token(userId, role, JwtClaimNames.ACCESS_TOKEN, 600);
    }

    static String bearerRefreshToken(UUID userId, String role) {
        return "Bearer " + token(userId, role, JwtClaimNames.REFRESH_TOKEN, 600);
    }

    static String bearerExpired(UUID userId, String role) {
        return "Bearer " + token(userId, role, JwtClaimNames.ACCESS_TOKEN, -600);
    }

    private static String token(UUID userId, String role, String type, long expiresInSeconds) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(userId.toString())
                .claim(JwtClaimNames.EMAIL, role.toLowerCase() + "@test.local")
                .claim(JwtClaimNames.ROLES, List.of(role))
                .claim(JwtClaimNames.TOKEN_TYPE, type)
                .issuedAt(Date.from(now.minusSeconds(1200)))
                .expiration(Date.from(now.plusSeconds(expiresInSeconds)))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET)))
                .compact();
    }
}
