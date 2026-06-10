package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    private static final int CODE_TTL_SECONDS = 900;
    private final UserRepository userRepository;
    private final VerificationLevelService verificationLevelService;
    private final SecureRandom random = new SecureRandom();

    @Transactional
    public boolean requestVerify(UUID userId, String email) {
        if (email == null || !email.matches(".+@.+\\..+")) {
            return false;
        }
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) return false;
        String code = String.format("%06d", random.nextInt(1_000_000));
        u.setEmail(email.trim().toLowerCase());
        u.setEmailVerified(false);
        u.setEmailVerifiedAt(null);
        u.setEmailVerifyCode(code);
        u.setEmailVerifyExpiresAt(Instant.now().plusSeconds(CODE_TTL_SECONDS));
        userRepository.save(u);
        log.info("Email verification code for user {}: {} (dev log; подключите SMTP в production)", userId, code);
        return true;
    }

    @Transactional
    public boolean confirm(UUID userId, String code) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null || code == null || code.isBlank()) return false;
        if (u.getEmailVerifyCode() == null || u.getEmailVerifyExpiresAt() == null) return false;
        if (u.getEmailVerifyExpiresAt().isBefore(Instant.now())) return false;
        if (!u.getEmailVerifyCode().equals(code.trim())) return false;
        u.setEmailVerified(true);
        u.setEmailVerifiedAt(Instant.now());
        u.setEmailVerifyCode(null);
        u.setEmailVerifyExpiresAt(null);
        userRepository.save(u);
        verificationLevelService.refreshIdentifiedLevel(userId);
        return true;
    }

    public Optional<String> devCode(UUID userId) {
        return userRepository.findById(userId)
                .filter(u -> u.getEmailVerifyCode() != null)
                .map(User::getEmailVerifyCode);
    }
}
