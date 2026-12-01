package com.inghubs.ticketing.auth;

import com.inghubs.ticketing.audit.AuditAction;
import com.inghubs.ticketing.audit.AuditResourceType;
import com.inghubs.ticketing.audit.AuditService;
import com.inghubs.ticketing.auth.dto.AuthDtos.LoginRequest;
import com.inghubs.ticketing.auth.dto.AuthDtos.RefreshRequest;
import com.inghubs.ticketing.auth.dto.AuthDtos.RegisterRequest;
import com.inghubs.ticketing.auth.dto.AuthDtos.TokenResponse;
import com.inghubs.ticketing.common.BusinessConflictException;
import io.jsonwebtoken.JwtException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

@Service
public class AuthService {

    private static final String INVALID_CREDENTIALS = "Invalid email or password";

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService auditService;
    /** Compared against when the email is unknown, so response time does not reveal registered emails. */
    private final String dummyPasswordHash;

    public AuthService(UserRepository userRepository,
                       RefreshTokenRepository refreshTokenRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService,
                       AuditService auditService) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.auditService = auditService;
        this.dummyPasswordHash = passwordEncoder.encode("timing-attack-mitigation");
    }

    @Transactional
    public TokenResponse register(RegisterRequest request) {
        String normalizedEmail = normalize(request.email());
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new BusinessConflictException("Email is already registered.");
        }

        // Self-registration can never grant ADMIN; anything other than ORGANIZER becomes CUSTOMER.
        Role assignedRole = (request.role() == Role.ORGANIZER) ? Role.ORGANIZER : Role.CUSTOMER;

        User user = new User(normalizedEmail, passwordEncoder.encode(request.password()), Set.of(assignedRole));
        user.updateLastLogin();
        userRepository.save(user);

        auditService.record(user.getId(), AuditAction.USER_REGISTERED, AuditResourceType.USER, user.getId());
        return issueTokensForUser(user);
    }

    /**
     * Deliberately not one transaction: a failed login must still commit its audit record,
     * so each write below runs in its own repository transaction.
     */
    public TokenResponse login(LoginRequest request) {
        Optional<User> candidate = userRepository.findByEmail(normalize(request.email()));
        String hashToCheck = candidate.map(User::getPasswordHash).orElse(dummyPasswordHash);
        boolean passwordMatches = passwordEncoder.matches(request.password(), hashToCheck);

        if (candidate.isEmpty() || !passwordMatches) {
            Object actor = candidate.map(User::getId).orElse(null);
            auditService.record(actor, AuditAction.LOGIN_FAILED, AuditResourceType.USER, actor);
            throw new BadCredentialsException(INVALID_CREDENTIALS);
        }

        User user = candidate.get();
        user.updateLastLogin();
        userRepository.save(user);

        auditService.record(user.getId(), AuditAction.LOGIN_SUCCEEDED, AuditResourceType.USER, user.getId());
        return issueTokensForUser(user);
    }

    /** Refresh-token rotation: the presented token is revoked and a new pair is issued. */
    @Transactional
    public TokenResponse refresh(RefreshRequest request) {
        try {
            jwtService.parseRefreshToken(request.refreshToken());
        } catch (JwtException | IllegalArgumentException e) {
            throw new BadCredentialsException("Malformed or invalid refresh token");
        }

        RefreshToken storedToken = refreshTokenRepository.findByToken(request.refreshToken())
                .orElseThrow(() -> new BadCredentialsException("Invalid refresh token"));

        if (storedToken.isRevoked() || storedToken.isExpired()) {
            throw new BadCredentialsException("Refresh token is expired or revoked");
        }

        storedToken.revoke();
        refreshTokenRepository.save(storedToken);

        User user = userRepository.findById(storedToken.getUserId())
                .orElseThrow(() -> new BadCredentialsException("User not found"));

        auditService.record(user.getId(), AuditAction.TOKEN_REFRESHED, AuditResourceType.USER, user.getId());
        return issueTokensForUser(user);
    }

    private TokenResponse issueTokensForUser(User user) {
        String accessToken = jwtService.generateAccessToken(user);
        String refreshTokenValue = jwtService.generateRefreshToken(user);

        refreshTokenRepository.save(new RefreshToken(
                refreshTokenValue,
                user.getId(),
                jwtService.getRefreshTokenExpiryInstant()
        ));

        return new TokenResponse(
                accessToken,
                refreshTokenValue,
                "Bearer",
                jwtService.getAccessTokenExpirationSeconds(),
                user.getId(),
                user.getEmail(),
                user.getRoles()
        );
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
