package com.inghubs.ticketing.auth;

import com.inghubs.ticketing.auth.dto.AuthDtos.*;
import com.inghubs.ticketing.common.BusinessConflictException;
import io.jsonwebtoken.JwtException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(UserRepository userRepository,
                       RefreshTokenRepository refreshTokenRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public TokenResponse register(RegisterRequest request) {
        String normalizedEmail = request.email().toLowerCase().trim();
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new BusinessConflictException("Email is already registered: " + normalizedEmail);
        }

        // GÃ¼venlik kuralÄ±: Self-register ile ADMIN olunamaz
        Role assignedRole = (request.role() == Role.ORGANIZER) ? Role.ORGANIZER : Role.CUSTOMER;

        User user = new User(normalizedEmail, passwordEncoder.encode(request.password()), Set.of(assignedRole));
        user.updateLastLogin();
        userRepository.save(user);

        return issueTokensForUser(user);
    }

    @Transactional
    public TokenResponse login(LoginRequest request) {
        User user = userRepository.findByEmail(request.email().toLowerCase().trim())
                .orElseThrow(() -> new BadCredentialsException("Invalid email or password"));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new BadCredentialsException("Invalid email or password");
        }

        user.updateLastLogin();
        userRepository.save(user);

        return issueTokensForUser(user);
    }

    @Transactional
    public TokenResponse refresh(RefreshRequest request) {
        RefreshToken storedToken = refreshTokenRepository.findByToken(request.refreshToken())
                .orElseThrow(() -> new BadCredentialsException("Invalid refresh token"));

        if (storedToken.isRevoked() || storedToken.isExpired()) {
            throw new BadCredentialsException("Refresh token is expired or revoked");
        }

        try {
            jwtService.parseAndValidate(request.refreshToken());
        } catch (JwtException e) {
            throw new BadCredentialsException("Malformed or invalid refresh token");
        }

        // Refresh Token Rotation: Eski token'Ä± iptal et, yenisini Ã¼ret
        storedToken.revoke();
        refreshTokenRepository.save(storedToken);

        UUID userId = storedToken.getUserId();
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BadCredentialsException("User not found"));

        return issueTokensForUser(user);
    }

    private TokenResponse issueTokensForUser(User user) {
        String accessToken = jwtService.generateAccessToken(user);
        String refreshTokenValue = jwtService.generateRefreshToken(user);

        RefreshToken refreshToken = new RefreshToken(
                refreshTokenValue,
                user.getId(),
                jwtService.getRefreshTokenExpiryInstant()
        );
        refreshTokenRepository.save(refreshToken);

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
}
