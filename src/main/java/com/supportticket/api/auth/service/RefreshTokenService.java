package com.supportticket.api.auth.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.supportticket.api.auth.entity.RefreshToken;
import com.supportticket.api.auth.repository.RefreshTokenRepository;
import com.supportticket.api.common.exception.InvalidTokenException;
import com.supportticket.api.security.JwtProperties;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;
import org.springframework.security.authentication.DisabledException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private final RefreshTokenRepository repository;
    private final UserRepository userRepository;
    private final JwtProperties props;

    @Transactional
    public String create(Long userId) {
        return createToken(userRepository.getReferenceById(userId));
    }

    private String createToken(User user) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);

        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = Instant.now().plus(props.refreshTokenDays(), ChronoUnit.DAYS);

        repository.save(new RefreshToken(user, hash(raw), expiresAt));
        return raw;
    }

    @Transactional(noRollbackFor = InvalidTokenException.class)
    public User consume(String rawToken) {
        RefreshToken refreshToken = repository.findByTokenHash(hash(rawToken))
                .orElseThrow(() -> new InvalidTokenException("Invalid refresh token"));

        User user = refreshToken.getUser();
        Long id = user.getId();

        if (refreshToken.isRevoked()) {
            repository.revokeAllByUserId(id);
            throw new InvalidTokenException("Invalid refresh token");
        }

        if (refreshToken.isExpired()) {
            throw new InvalidTokenException("Refresh token expired");
        }

        if (!user.isEnabled()) {
            throw new DisabledException("Account is disabled");
        }

        int updated = repository.revokeIfActive(refreshToken.getId());
        if (updated == 0) {
            repository.revokeAllByUserId(id);
            throw new InvalidTokenException("Invalid refresh token");
        }
        return user;
    }

    @Transactional
    public void revoke(String rawToken) {
        repository.findByTokenHash(hash(rawToken)).ifPresent(token -> token.revoke());
    }

    private String hash(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}