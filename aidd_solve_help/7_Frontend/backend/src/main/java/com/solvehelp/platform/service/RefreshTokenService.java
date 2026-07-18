package com.solvehelp.platform.service;

import com.solvehelp.platform.config.JwtProperties;
import com.solvehelp.platform.domain.RefreshToken;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.RefreshTokenRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.security.JwtUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final JwtUtil jwtUtil;
    private final JwtProperties jwtProperties;

    public record TokenPair(String accessToken, String refreshToken, UUID userId) {}

    @Transactional
    public TokenPair issueForUser(User user, String userAgent, String ipAddress) {
        if (user == null || !user.isAccountActive()) {
            throw new IllegalStateException("Account is not active");
        }
        String subject = user.getPhone() != null ? user.getPhone()
                : (user.getEmail() != null ? user.getEmail() : user.getId().toString());
        String access = jwtUtil.generateAccessToken(user.getId(), subject, user.getRole());
        String rawRefresh = generateRawRefreshToken();
        persistRefresh(user.getId(), rawRefresh, userAgent, ipAddress);
        return new TokenPair(access, rawRefresh, user.getId());
    }

    /**
     * Ротация refresh-токена: старый отзывается, выдаётся новая пара access+refresh.
     */
    @Transactional
    public Optional<TokenPair> rotate(String rawRefreshToken, String userAgent, String ipAddress) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return Optional.empty();
        }
        String hash = sha256Hex(rawRefreshToken.trim());
        RefreshToken stored = refreshTokenRepository.findByTokenHash(hash).orElse(null);
        if (stored == null || !stored.isActive(Instant.now())) {
            return Optional.empty();
        }
        User user = userRepository.findById(stored.getUserId()).orElse(null);
        if (user == null || !user.isAccountActive()) {
            return Optional.empty();
        }
        String subject = user.getPhone() != null ? user.getPhone()
                : (user.getEmail() != null ? user.getEmail() : user.getId().toString());
        String newAccess = jwtUtil.generateAccessToken(user.getId(), subject, user.getRole());
        String newRawRefresh = generateRawRefreshToken();
        RefreshToken replacement = persistRefresh(user.getId(), newRawRefresh, userAgent, ipAddress);
        stored.setRevokedAt(Instant.now());
        stored.setReplacedById(replacement.getId());
        refreshTokenRepository.save(stored);
        return Optional.of(new TokenPair(newAccess, newRawRefresh, user.getId()));
    }

    @Transactional
    public void revoke(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        refreshTokenRepository.findByTokenHash(sha256Hex(rawRefreshToken.trim()))
                .filter(t -> t.getRevokedAt() == null)
                .ifPresent(t -> {
                    t.setRevokedAt(Instant.now());
                    refreshTokenRepository.save(t);
                });
    }

    private RefreshToken persistRefresh(UUID userId, String rawToken, String userAgent, String ipAddress) {
        Instant now = Instant.now();
        return refreshTokenRepository.save(RefreshToken.builder()
                .userId(userId)
                .tokenHash(sha256Hex(rawToken))
                .expiresAt(now.plusMillis(jwtProperties.getRefreshExpirationMs()))
                .createdAt(now)
                .userAgent(truncate(userAgent, 512))
                .ipAddress(truncate(ipAddress, 64))
                .build());
    }

    private static String generateRawRefreshToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
