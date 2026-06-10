package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.RegistrationCode;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.RegistrationCodeRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.security.JwtUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final int CODE_EXPIRY_SECONDS = 300;
    /** Stub code for development; any phone can confirm with this code. */
    private static final String STUB_CODE = "123456";

    private final UserRepository userRepository;
    private final RegistrationCodeRepository codeRepository;
    private final SmsGateway smsGateway;
    private final JwtUtil jwtUtil;
    private final ChildPublicIdService childPublicIdService;

    @Transactional
    public Optional<Integer> registerRequest(String phone) {
        if (phone == null || !phone.matches("\\+?[0-9]{10,15}")) {
            return Optional.empty();
        }
        Instant expiresAt = Instant.now().plusSeconds(CODE_EXPIRY_SECONDS);
        codeRepository.save(RegistrationCode.builder()
                .phone(phone)
                .code(STUB_CODE)
                .expiresAt(expiresAt)
                .build());
        smsGateway.sendCode(phone, STUB_CODE);
        return Optional.of(CODE_EXPIRY_SECONDS);
    }

    @Transactional
    public Optional<AuthResult> registerConfirm(String phone, String code,
                                                String firstName, String lastName, String email,
                                                LocalDate dateOfBirth) {
        if (phone == null || code == null) {
            return Optional.empty();
        }
        Optional<RegistrationCode> opt = codeRepository.findById(phone);
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        RegistrationCode rc = opt.get();
        if (!rc.getCode().equals(code) || rc.getExpiresAt().isBefore(Instant.now())) {
            return Optional.empty();
        }
        codeRepository.delete(rc);

        User user = userRepository.findByPhone(phone).orElse(null);
        if (user != null) {
            applyRegistrationNames(user, firstName, lastName);
            if (dateOfBirth != null) {
                user.setDateOfBirth(dateOfBirth);
            }
            user = userRepository.save(user);
            if (ChildProfilePolicy.isChildAccount(user)) {
                childPublicIdService.ensureForUser(user);
            }
        } else if (email != null && !email.isBlank()) {
            Optional<User> byEmail = userRepository.findByEmail(email);
            if (byEmail.isPresent()) {
                User existing = byEmail.get();
                if (existing.getPhone() != null && !existing.getPhone().isBlank()) {
                    throw new IllegalStateException("Email уже занят другим аккаунтом");
                }
                existing.setPhone(phone);
                applyRegistrationNames(existing, firstName, lastName);
                if (dateOfBirth != null) {
                    existing.setDateOfBirth(dateOfBirth);
                }
                user = userRepository.save(existing);
                if (ChildProfilePolicy.isChildAccount(user)) {
                    childPublicIdService.ensureForUser(user);
                }
            } else {
                user = userRepository.save(buildNewUser(phone, firstName, lastName, email, dateOfBirth));
                if (ChildProfilePolicy.isChildAccount(user)) {
                    childPublicIdService.ensureForUser(user);
                }
            }
        } else {
            user = userRepository.save(buildNewUser(phone, firstName, lastName, null, dateOfBirth));
            if (ChildProfilePolicy.isChildAccount(user)) {
                childPublicIdService.ensureForUser(user);
            }
        }

        String subject = user.getPhone() != null ? user.getPhone() : (user.getEmail() != null ? user.getEmail() : user.getId().toString());
        String token = jwtUtil.generateToken(user.getId(), subject, user.getRole());
        return Optional.of(new AuthResult(user.getId(), token));
    }

    public record AuthResult(UUID userId, String accessToken) {}

    private static void applyRegistrationNames(User user, String firstName, String lastName) {
        if (firstName != null && !firstName.isBlank()) {
            user.setFirstName(firstName.trim());
        }
        if (lastName != null && !lastName.isBlank()) {
            user.setLastName(lastName.trim());
        } else {
            // В форме регистрации фамилии нет — не оставляем старую из демо/прошлого входа.
            user.setLastName(null);
        }
    }

    private static User buildNewUser(String phone, String firstName, String lastName, String email, LocalDate dateOfBirth) {
        return User.builder()
                .phone(phone)
                .firstName(trimOrNull(firstName))
                .lastName(trimOrNull(lastName))
                .email(email != null && !email.isBlank() ? email.trim() : null)
                .dateOfBirth(dateOfBirth)
                .verificationStatus("not_verified")
                .verificationLevel(1)
                .registeredAt(Instant.now())
                .role("USER")
                .balanceRub(new BigDecimal("5000"))
                .build();
    }

    private static String trimOrNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return s.trim();
    }
}
