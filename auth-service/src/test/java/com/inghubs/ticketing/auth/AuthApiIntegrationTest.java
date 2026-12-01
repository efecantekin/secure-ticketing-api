package com.inghubs.ticketing.auth;

import com.inghubs.ticketing.audit.AuditAction;
import com.inghubs.ticketing.audit.AuditLog;
import com.inghubs.ticketing.audit.AuditLogRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** End-to-end auth flow against H2: register, login, refresh rotation, error model and audit trail. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Value("${security.jwt.secret}")
    private String jwtSecret;

    @Test
    void seededUsersCanLogInAndReceiveSignedAccessTokenWithRoleClaims() throws Exception {
        JsonNode body = login("admin@inghubs.com", "Admin123!")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.roles[0]").value("ADMIN"))
                .andReturn().getResponse().getContentAsString().transform(this::readJson);

        Claims claims = Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtSecret)))
                .build()
                .parseSignedClaims(body.get("accessToken").asString())
                .getPayload();
        assertThat(claims.get("type", String.class)).isEqualTo("ACCESS");
        assertThat(claims.get("email", String.class)).isEqualTo("admin@inghubs.com");
        assertThat(claims.get("roles", List.class)).containsExactly("ADMIN");
        assertThat(userRepository.findByEmail("admin@inghubs.com").orElseThrow().getLastLoginAt()).isNotNull();
    }

    @Test
    void registerCreatesCustomerByDefaultAndStoresBcryptHash() throws Exception {
        String email = uniqueEmail();

        register(email, "Password123!", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.roles[0]").value("CUSTOMER"));

        User user = userRepository.findByEmail(email).orElseThrow();
        assertThat(user.getPasswordHash()).startsWith("$2");
        assertThat(user.getCreatedAt()).isNotNull();
    }

    @Test
    void selfRegistrationCannotEscalateToAdmin() throws Exception {
        register(uniqueEmail(), "Password123!", "ADMIN")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roles[0]").value("CUSTOMER"));
    }

    @Test
    void duplicateEmailIsRejectedWith409() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!", null).andExpect(status().isCreated());

        register(email.toUpperCase(), "Password123!", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void invalidRegistrationIsRejectedWithFieldErrors() throws Exception {
        register("not-an-email", "short", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.email").exists())
                .andExpect(jsonPath("$.validationErrors.password").exists());
    }

    @Test
    void wrongPasswordReturns401AndIsAudited() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!", null).andExpect(status().isCreated());
        UUID userId = userRepository.findByEmail(email).orElseThrow().getId();

        login(email, "WrongPassword!")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));

        assertThat(auditLogRepository.findByResourceIdOrderByCreatedAtAsc(userId.toString()))
                .extracting(AuditLog::getAction)
                .containsExactly(AuditAction.USER_REGISTERED, AuditAction.LOGIN_FAILED);
    }

    @Test
    void refreshRotatesTokensAndOldRefreshTokenCannotBeReused() throws Exception {
        JsonNode tokens = readJson(register(uniqueEmail(), "Password123!", "ORGANIZER")
                .andReturn().getResponse().getContentAsString());
        String firstRefresh = tokens.get("refreshToken").asString();

        JsonNode rotated = readJson(refresh(firstRefresh)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(rotated.get("refreshToken").asString()).isNotEqualTo(firstRefresh);

        refresh(firstRefresh).andExpect(status().isUnauthorized());
        refresh(rotated.get("refreshToken").asString()).andExpect(status().isOk());
    }

    @Test
    void accessTokenCannotBeUsedAsRefreshToken() throws Exception {
        JsonNode tokens = readJson(register(uniqueEmail(), "Password123!", null)
                .andReturn().getResponse().getContentAsString());

        refresh(tokens.get("accessToken").asString()).andExpect(status().isUnauthorized());
    }

    @Test
    void malformedJsonReturns400() throws Exception {
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed request body."));
    }

    @Test
    void healthAndOpenApiArePublic() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"));
    }

    @Test
    void unknownProtectedEndpointRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    private ResultActions register(String email, String password, String role) throws Exception {
        String roleJson = role == null ? "" : ", \"role\": \"" + role + "\"";
        return mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + email + "\", \"password\": \"" + password + "\"" + roleJson + "}"));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + email + "\", \"password\": \"" + password + "\"}"));
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\": \"" + refreshToken + "\"}"));
    }

    private JsonNode readJson(String json) {
        return objectMapper.readTree(json);
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }
}
