package com.inghubs.ticketing.auth;

import com.inghubs.ticketing.security.JwtClaimNames;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Issues HS256-signed access and refresh tokens. Access tokens carry the user's email and roles;
 * refresh tokens carry only the subject and a unique id, and are also stored server-side so they
 * can be rotated and revoked.
 */
@Service
public class JwtService {

    private final SecretKey secretKey;
    private final long accessTokenExpirationMs;
    private final long refreshTokenExpirationMs;

    public JwtService(
            @Value("${security.jwt.secret}") String base64Secret,
            @Value("${security.jwt.access-token-expiration-ms}") long accessTokenExpirationMs,
            @Value("${security.jwt.refresh-token-expiration-ms}") long refreshTokenExpirationMs) {
        this.secretKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(base64Secret));
        this.accessTokenExpirationMs = accessTokenExpirationMs;
        this.refreshTokenExpirationMs = refreshTokenExpirationMs;
    }

    public String generateAccessToken(User user) {
        Instant now = Instant.now();
        List<String> roleNames = user.getRoles().stream().map(Enum::name).sorted().toList();

        return Jwts.builder()
                .subject(user.getId().toString())
                .claim(JwtClaimNames.EMAIL, user.getEmail())
                .claim(JwtClaimNames.ROLES, roleNames)
                .claim(JwtClaimNames.TOKEN_TYPE, JwtClaimNames.ACCESS_TOKEN)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusMillis(accessTokenExpirationMs)))
                .signWith(secretKey)
                .compact();
    }

    public String generateRefreshToken(User user) {
        Instant now = Instant.now();
        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(user.getId().toString())
                .claim(JwtClaimNames.TOKEN_TYPE, JwtClaimNames.REFRESH_TOKEN)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusMillis(refreshTokenExpirationMs)))
                .signWith(secretKey)
                .compact();
    }

    /**
     * Verifies signature and expiry and checks that the token is a refresh token.
     *
     * @throws JwtException if the token is invalid or is not a refresh token
     */
    public Claims parseRefreshToken(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        if (!JwtClaimNames.REFRESH_TOKEN.equals(claims.get(JwtClaimNames.TOKEN_TYPE, String.class))) {
            throw new JwtException("Token is not a refresh token.");
        }
        return claims;
    }

    public long getAccessTokenExpirationSeconds() {
        return accessTokenExpirationMs / 1000;
    }

    public Instant getRefreshTokenExpiryInstant() {
        return Instant.now().plusMillis(refreshTokenExpirationMs);
    }
}
