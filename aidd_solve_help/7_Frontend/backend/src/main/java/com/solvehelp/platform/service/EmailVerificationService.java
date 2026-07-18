package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.util.EmailDomainValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    private static final int CODE_TTL_SECONDS = 900;
    private final UserRepository userRepository;
    private final VerificationLevelService verificationLevelService;
    private final EmailSender emailSender;
    private final SecureRandom random = new SecureRandom();

    @Value("${app.dev.expose-codes:false}")
    private boolean exposeDevCodes;

    @Transactional
    public boolean requestVerify(UUID userId, String email) {
        EmailDomainValidator.validateAllowed(email);
        String normalized = EmailDomainValidator.normalize(email);
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) return false;
        String current = u.getEmail() != null ? u.getEmail().trim() : "";
        // Уже подтверждённый email (в т.ч. из VK ID) — не сбрасываем флаг
        if (u.isEmailVerified() && current.equalsIgnoreCase(normalized)) {
            return true;
        }
        String code = String.format("%06d", random.nextInt(1_000_000));
        u.setEmail(normalized);
        u.setEmailVerified(false);
        u.setEmailVerifiedAt(null);
        u.setEmailVerifyCode(code);
        u.setEmailVerifyExpiresAt(Instant.now().plusSeconds(CODE_TTL_SECONDS));
        userRepository.save(u);
        try {
            emailSender.sendVerificationCode(u.getEmail(), code);
        } catch (EmailNotConfiguredException e) {
            return false;
        }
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

    /** Код для UI разработки — только при app.dev.expose-codes=true (dev-профиль). */
    public Optional<String> devCode(UUID userId) {
        if (!exposeDevCodes) {
            return Optional.empty();
        }
        return userRepository.findById(userId)
                .filter(u -> u.getEmailVerifyCode() != null)
                .map(User::getEmailVerifyCode);
    }
}
