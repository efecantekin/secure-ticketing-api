package com.inghubs.ticketing.auth;

import com.inghubs.ticketing.audit.AuditAction;
import com.inghubs.ticketing.audit.AuditResourceType;
import com.inghubs.ticketing.audit.AuditService;
import com.inghubs.ticketing.auth.dto.AuthDtos.LoginRequest;
import com.inghubs.ticketing.auth.dto.AuthDtos.RefreshRequest;
import com.inghubs.ticketing.auth.dto.AuthDtos.RegisterRequest;
import com.inghubs.ticketing.auth.dto.AuthDtos.TokenResponse;
import com.inghubs.ticketing.common.BusinessConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private static final String SECRET = "404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970";

    private final UserRepository userRepository = mock(UserRepository.class);
    private final RefreshTokenRepository refreshTokenRepository = mock(RefreshTokenRepository.class);
    private final AuditService auditService = mock(AuditService.class);
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
    private final JwtService jwtService = new JwtService(SECRET, 60_000, 120_000);
    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(userRepository, refreshTokenRepository, passwordEncoder, jwtService, auditService);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> withId(inv.getArgument(0)));
    }

    @Test
    void registerHashesPasswordWithBcryptAndNeverGrantsAdmin() {
        when(userRepository.existsByEmail("eve@example.com")).thenReturn(false);

        TokenResponse response = authService.register(new RegisterRequest(" Eve@Example.com ", "Password123!", Role.ADMIN));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertThat(saved.getValue().getEmail()).isEqualTo("eve@example.com");
        assertThat(saved.getValue().getPasswordHash()).startsWith("$2").isNotEqualTo("Password123!");
        assertThat(saved.getValue().getRoles()).containsExactly(Role.CUSTOMER);
        assertThat(response.roles()).containsExactly(Role.CUSTOMER);
        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNotBlank();
        verify(auditService).record(any(), eq(AuditAction.USER_REGISTERED), eq(AuditResourceType.USER), any());
    }

    @Test
    void registerAllowsOrganizerRole() {
        TokenResponse response = authService.register(new RegisterRequest("org@example.com", "Password123!", Role.ORGANIZER));

        assertThat(response.roles()).containsExactly(Role.ORGANIZER);
    }

    @Test
    void registerRejectsDuplicateEmail() {
        when(userRepository.existsByEmail("dup@example.com")).thenReturn(true);
        RegisterRequest request = new RegisterRequest("dup@example.com", "Password123!", null);

        assertThatThrownBy(() -> authService.register(request)).isInstanceOf(BusinessConflictException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    void loginSucceedsWithCorrectPasswordAndUpdatesLastLogin() {
        User user = existingUser("cust@example.com", "Customer123!", Role.CUSTOMER);

        TokenResponse response = authService.login(new LoginRequest("cust@example.com", "Customer123!"));

        assertThat(response.userId()).isEqualTo(user.getId());
        assertThat(user.getLastLoginAt()).isNotNull();
        verify(auditService).record(user.getId(), AuditAction.LOGIN_SUCCEEDED, AuditResourceType.USER, user.getId());
    }

    @Test
    void loginWithWrongPasswordFailsAndIsAudited() {
        User user = existingUser("cust@example.com", "Customer123!", Role.CUSTOMER);
        LoginRequest request = new LoginRequest("cust@example.com", "wrong-password");

        assertThatThrownBy(() -> authService.login(request)).isInstanceOf(BadCredentialsException.class);
        verify(auditService).record(user.getId(), AuditAction.LOGIN_FAILED, AuditResourceType.USER, user.getId());
    }

    @Test
    void loginWithUnknownEmailFailsWithSameMessage() {
        when(userRepository.findByEmail(anyString())).thenReturn(Optional.empty());
        LoginRequest request = new LoginRequest("nobody@example.com", "whatever");

        assertThatThrownBy(() -> authService.login(request))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid email or password");
        verify(auditService).record(null, AuditAction.LOGIN_FAILED, AuditResourceType.USER, null);
    }

    @Test
    void refreshRotatesTokenAndRevokesThePresentedOne() {
        User user = existingUser("cust@example.com", "Customer123!", Role.CUSTOMER);
        String refreshToken = jwtService.generateRefreshToken(user);
        RefreshToken stored = new RefreshToken(refreshToken, user.getId(), Instant.now().plusSeconds(60));
        when(refreshTokenRepository.findByToken(refreshToken)).thenReturn(Optional.of(stored));
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));

        TokenResponse response = authService.refresh(new RefreshRequest(refreshToken));

        assertThat(stored.isRevoked()).isTrue();
        assertThat(response.refreshToken()).isNotEqualTo(refreshToken);
        verify(auditService).record(user.getId(), AuditAction.TOKEN_REFRESHED, AuditResourceType.USER, user.getId());
    }

    @Test
    void refreshRejectsRevokedToken() {
        User user = existingUser("cust@example.com", "Customer123!", Role.CUSTOMER);
        String refreshToken = jwtService.generateRefreshToken(user);
        RefreshToken stored = new RefreshToken(refreshToken, user.getId(), Instant.now().plusSeconds(60));
        stored.revoke();
        when(refreshTokenRepository.findByToken(refreshToken)).thenReturn(Optional.of(stored));
        RefreshRequest request = new RefreshRequest(refreshToken);

        assertThatThrownBy(() -> authService.refresh(request)).isInstanceOf(BadCredentialsException.class);
    }

    @Test
    void refreshRejectsAccessToken() {
        User user = existingUser("cust@example.com", "Customer123!", Role.CUSTOMER);
        RefreshRequest request = new RefreshRequest(jwtService.generateAccessToken(user));

        assertThatThrownBy(() -> authService.refresh(request))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("invalid refresh token");
        verify(refreshTokenRepository, never()).findByToken(anyString());
    }

    @Test
    void refreshRejectsGarbage() {
        RefreshRequest request = new RefreshRequest("not-a-jwt");

        assertThatThrownBy(() -> authService.refresh(request)).isInstanceOf(BadCredentialsException.class);
    }

    private User existingUser(String email, String rawPassword, Role role) {
        User user = withId(new User(email, passwordEncoder.encode(rawPassword), Set.of(role)));
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
        return user;
    }

    private static User withId(User user) {
        if (user.getId() == null) {
            ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        }
        return user;
    }
}
