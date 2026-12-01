package com.inghubs.ticketing.security;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenValidatorTest {

    private static final String SECRET = "404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970";
    private static final String OTHER_SECRET = "5A7134743777217A25432A462D4A614E645267556B58703273357638792F423F";

    private final JwtTokenValidator validator = new JwtTokenValidator(SECRET);
    private final UUID userId = UUID.randomUUID();

    @Test
    void acceptsValidAccessTokenAndBuildsPrincipal() {
        UserPrincipal principal = validator.parseAccessToken(
                token(SECRET, JwtClaimNames.ACCESS_TOKEN, List.of("ORGANIZER"), 60));

        assertThat(principal.id()).isEqualTo(userId);
        assertThat(principal.email()).isEqualTo("user@example.com");
        assertThat(principal.role()).isEqualTo("ORGANIZER");
        assertThat(principal.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_ORGANIZER");
        assertThat(principal.isAdmin()).isFalse();
    }

    @Test
    void rejectsRefreshTokenUsedAsAccessToken() {
        String refreshToken = token(SECRET, JwtClaimNames.REFRESH_TOKEN, List.of("CUSTOMER"), 60);

        assertThatThrownBy(() -> validator.parseAccessToken(refreshToken))
                .isInstanceOf(JwtException.class)
                .hasMessageContaining("access tokens");
    }

    @Test
    void rejectsTokenWithoutType() {
        String untyped = token(SECRET, null, List.of("ADMIN"), 60);

        assertThatThrownBy(() -> validator.parseAccessToken(untyped)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTokenWithoutRoles() {
        String roleless = token(SECRET, JwtClaimNames.ACCESS_TOKEN, List.of(), 60);

        assertThatThrownBy(() -> validator.parseAccessToken(roleless))
                .isInstanceOf(JwtException.class)
                .hasMessageContaining("role");
    }

    @Test
    void rejectsExpiredToken() {
        String expired = token(SECRET, JwtClaimNames.ACCESS_TOKEN, List.of("ADMIN"), -60);

        assertThatThrownBy(() -> validator.parseAccessToken(expired)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTokenSignedWithAnotherKey() {
        String foreign = token(OTHER_SECRET, JwtClaimNames.ACCESS_TOKEN, List.of("ADMIN"), 60);

        assertThatThrownBy(() -> validator.parseAccessToken(foreign)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTokenWhosePayloadWasTamperedWith() {
        String[] parts = token(SECRET, JwtClaimNames.ACCESS_TOKEN, List.of("CUSTOMER"), 60).split("\\.");
        String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"" + userId + "\",\"roles\":[\"ADMIN\"],\"type\":\"ACCESS\"}")
                        .getBytes(StandardCharsets.UTF_8));
        String forged = parts[0] + "." + forgedPayload + "." + parts[2];

        assertThatThrownBy(() -> validator.parseAccessToken(forged)).isInstanceOf(JwtException.class);
    }

    private String token(String secret, String type, List<String> roles, long expiresInSeconds) {
        Instant now = Instant.now();
        JwtBuilder builder = Jwts.builder()
                .subject(userId.toString())
                .claim(JwtClaimNames.EMAIL, "user@example.com")
                .claim(JwtClaimNames.ROLES, roles)
                .issuedAt(Date.from(now.minusSeconds(120)))
                .expiration(Date.from(now.plusSeconds(expiresInSeconds)));
        if (type != null) {
            builder.claim(JwtClaimNames.TOKEN_TYPE, type);
        }
        return builder.signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret))).compact();
    }
}
