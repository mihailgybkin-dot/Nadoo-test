package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.EmailRegistrationCode;
import com.solvehelp.platform.domain.RegistrationCode;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.EmailRegistrationCodeRepository;
import com.solvehelp.platform.repository.RegistrationCodeRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.util.EmailDomainValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final int SMS_CODE_EXPIRY_SECONDS = 300;
    private static final int EMAIL_CODE_EXPIRY_SECONDS = 900;
    private static final int MIN_PASSWORD_LENGTH = 8;

    public static final String PURPOSE_REGISTER = "REGISTER";
    public static final String PURPOSE_LOGIN = "LOGIN";
    public static final String PURPOSE_RESET = "RESET";

    private final UserRepository userRepository;
    private final RegistrationCodeRepository codeRepository;
    private final EmailRegistrationCodeRepository emailCodeRepository;
    private final SmsGateway smsGateway;
    private final EmailSender emailSender;
    private final RefreshTokenService refreshTokenService;
    private final ChildPublicIdService childPublicIdService;
    private final ConsentService consentService;
    private final AdminBootstrapService adminBootstrapService;
    private final VerificationLevelService verificationLevelService;
    private final PasswordEncoder passwordEncoder;
    private final SecureRandom secureRandom = new SecureRandom();

    /** Фиксированный код только в dev (application-dev.yml → app.sms.stub-code). */
    @Value("${app.sms.stub-code:}")
    private String smsStubCode;

    @Value("${app.dev.expose-codes:false}")
    private boolean exposeDevCodes;

    @Transactional
    public Optional<Integer> registerRequest(String phone) {
        if (phone == null || !phone.matches("\\+?[0-9]{10,15}")) {
            return Optional.empty();
        }
        String code = generateSmsCode();
        Instant expiresAt = Instant.now().plusSeconds(SMS_CODE_EXPIRY_SECONDS);
        codeRepository.save(RegistrationCode.builder()
                .phone(phone)
                .code(code)
                .expiresAt(expiresAt)
                .build());
        smsGateway.sendCode(phone, code);
        return Optional.of(SMS_CODE_EXPIRY_SECONDS);
    }

    public boolean isRegisteredPhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return false;
        }
        return userRepository.findByPhone(phone).filter(User::isAccountActive).isPresent();
    }

    public boolean isRegisteredEmail(String email) {
        String normalized = EmailDomainValidator.normalize(email);
        if (normalized == null || normalized.isBlank()) {
            return false;
        }
        return userRepository.findByEmail(normalized).filter(User::isAccountActive).isPresent();
    }

    public boolean hasPassword(String email) {
        String normalized = EmailDomainValidator.normalize(email);
        if (normalized == null) {
            return false;
        }
        return userRepository.findByEmail(normalized)
                .filter(User::isAccountActive)
                .map(u -> u.getPasswordHash() != null && !u.getPasswordHash().isBlank())
                .orElse(false);
    }

    public boolean hasPin(String email) {
        String normalized = EmailDomainValidator.normalize(email);
        if (normalized == null) {
            return false;
        }
        return userRepository.findByEmail(normalized)
                .filter(User::isAccountActive)
                .map(u -> u.getPinHash() != null && !u.getPinHash().isBlank())
                .orElse(false);
    }

    @Transactional
    public Optional<Integer> registerEmailRequest(String email, String firstName, String lastName,
                                                  LocalDate dateOfBirth, Boolean isChild,
                                                  String password) {
        EmailDomainValidator.validateAllowed(email);
        validatePassword(password);
        String normalized = EmailDomainValidator.normalize(email);
        String code = generateEmailCode();
        Instant expiresAt = Instant.now().plusSeconds(EMAIL_CODE_EXPIRY_SECONDS);
        emailCodeRepository.save(EmailRegistrationCode.builder()
                .email(normalized)
                .code(code)
                .expiresAt(expiresAt)
                .firstName(trimOrNull(firstName))
                .lastName(trimOrNull(lastName))
                .dateOfBirth(dateOfBirth)
                .isChild(isChild)
                .purpose(PURPOSE_REGISTER)
                .passwordHash(passwordEncoder.encode(password))
                .build());
        sendEmailCode(normalized, code);
        return Optional.of(EMAIL_CODE_EXPIRY_SECONDS);
    }

    @Transactional
    public Optional<Integer> loginEmailRequest(String email) {
        EmailDomainValidator.validateAllowed(email);
        String normalized = EmailDomainValidator.normalize(email);
        User user = userRepository.findByEmail(normalized).orElse(null);
        if (user == null || !user.isAccountActive()) {
            return Optional.empty();
        }
        String code = generateEmailCode();
        Instant expiresAt = Instant.now().plusSeconds(EMAIL_CODE_EXPIRY_SECONDS);
        emailCodeRepository.save(EmailRegistrationCode.builder()
                .email(normalized)
                .code(code)
                .expiresAt(expiresAt)
                .purpose(PURPOSE_LOGIN)
                .build());
        sendEmailCode(normalized, code);
        return Optional.of(EMAIL_CODE_EXPIRY_SECONDS);
    }

    @Transactional
    public Optional<Integer> forgotPasswordRequest(String email) {
        EmailDomainValidator.validateAllowed(email);
        String normalized = EmailDomainValidator.normalize(email);
        User user = userRepository.findByEmail(normalized).orElse(null);
        if (user == null || !user.isAccountActive()) {
            return Optional.empty();
        }
        String code = generateEmailCode();
        Instant expiresAt = Instant.now().plusSeconds(EMAIL_CODE_EXPIRY_SECONDS);
        emailCodeRepository.save(EmailRegistrationCode.builder()
                .email(normalized)
                .code(code)
                .expiresAt(expiresAt)
                .purpose(PURPOSE_RESET)
                .build());
        sendEmailCode(normalized, code);
        return Optional.of(EMAIL_CODE_EXPIRY_SECONDS);
    }

    @Transactional
    public Optional<AuthResult> registerEmailConfirm(String email, String code,
                                                     String firstName, String lastName,
                                                     LocalDate dateOfBirth,
                                                     boolean childRegistration,
                                                     boolean marketingConsent,
                                                     String password,
                                                     String userAgent, String ipAddress) {
        String normalized = EmailDomainValidator.normalize(email);
        if (normalized == null || code == null) {
            return Optional.empty();
        }
        Optional<EmailRegistrationCode> opt = emailCodeRepository.findById(normalized);
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        EmailRegistrationCode rc = opt.get();
        if (!rc.getCode().equals(code.trim()) || rc.getExpiresAt().isBefore(Instant.now())) {
            return Optional.empty();
        }
        if (PURPOSE_RESET.equals(rc.getPurpose())) {
            return Optional.empty();
        }
        emailCodeRepository.delete(rc);

        if (userRepository.findByEmail(normalized).filter(User::isAccountActive).isPresent()) {
            throw new IllegalStateException("Email уже зарегистрирован");
        }

        String resolvedFirstName = trimOrNull(firstName != null ? firstName : rc.getFirstName());
        String resolvedLastName = trimOrNull(lastName != null ? lastName : rc.getLastName());
        LocalDate resolvedDob = dateOfBirth != null ? dateOfBirth : rc.getDateOfBirth();
        boolean resolvedChild = childRegistration || Boolean.TRUE.equals(rc.getIsChild());

        String passwordHash = rc.getPasswordHash();
        if (password != null && !password.isBlank()) {
            validatePassword(password);
            passwordHash = passwordEncoder.encode(password);
        }
        if (passwordHash == null || passwordHash.isBlank()) {
            throw new IllegalArgumentException("Укажите пароль для регистрации");
        }

        User user = buildNewEmailUser(normalized, resolvedFirstName, resolvedLastName, resolvedDob);
        user.setPasswordHash(passwordHash);
        user = userRepository.save(user);
        if (ChildProfilePolicy.isChildAccount(user)) {
            childPublicIdService.ensureForUser(user);
        }

        if (ChildProfilePolicy.isChildAccount(user) || resolvedChild) {
            consentService.acceptChildRegistrationConsents(user.getId(), ipAddress, userAgent);
        } else {
            consentService.acceptAdultRegistrationConsents(user.getId(), marketingConsent, ipAddress, userAgent);
        }

        adminBootstrapService.promoteIfBootstrap(user);
        verificationLevelService.refreshIdentifiedLevel(user.getId());

        RefreshTokenService.TokenPair pair = refreshTokenService.issueForUser(user, userAgent, ipAddress);
        return Optional.of(new AuthResult(pair.userId(), pair.accessToken(), pair.refreshToken()));
    }

    @Transactional
    public Optional<AuthResult> loginEmailConfirm(String email, String code, String userAgent, String ipAddress) {
        return consumeEmailCodeAndLogin(email, code, null, userAgent, ipAddress);
    }

    @Transactional
    public Optional<AuthResult> forgotPasswordConfirm(String email, String code, String userAgent, String ipAddress) {
        return consumeEmailCodeAndLogin(email, code, PURPOSE_RESET, userAgent, ipAddress);
    }

    private Optional<AuthResult> consumeEmailCodeAndLogin(String email, String code, String requiredPurpose,
                                                          String userAgent, String ipAddress) {
        String normalized = EmailDomainValidator.normalize(email);
        if (normalized == null || code == null) {
            return Optional.empty();
        }
        Optional<EmailRegistrationCode> opt = emailCodeRepository.findById(normalized);
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        EmailRegistrationCode rc = opt.get();
        if (!rc.getCode().equals(code.trim()) || rc.getExpiresAt().isBefore(Instant.now())) {
            return Optional.empty();
        }
        if (requiredPurpose != null && rc.getPurpose() != null
                && !requiredPurpose.equals(rc.getPurpose())) {
            return Optional.empty();
        }
        emailCodeRepository.delete(rc);

        User user = userRepository.findByEmail(normalized).orElse(null);
        if (user == null || !user.isAccountActive()) {
            return Optional.empty();
        }

        adminBootstrapService.promoteIfBootstrap(user);

        RefreshTokenService.TokenPair pair = refreshTokenService.issueForUser(user, userAgent, ipAddress);
        return Optional.of(new AuthResult(pair.userId(), pair.accessToken(), pair.refreshToken()));
    }

    @Transactional
    public Optional<AuthResult> loginWithPassword(String email, String password, String userAgent, String ipAddress) {
        EmailDomainValidator.validateAllowed(email);
        String normalized = EmailDomainValidator.normalize(email);
        if (normalized == null || password == null || password.isBlank()) {
            return Optional.empty();
        }
        User user = userRepository.findByEmail(normalized).orElse(null);
        if (user == null || !user.isAccountActive()) {
            return Optional.empty();
        }
        if (user.getPasswordHash() == null || user.getPasswordHash().isBlank()) {
            throw new IllegalStateException(
                    "Пароль ещё не задан. Нажмите «Забыли пароль», чтобы войти по коду из письма и задать пароль.");
        }
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            return Optional.empty();
        }
        adminBootstrapService.promoteIfBootstrap(user);
        RefreshTokenService.TokenPair pair = refreshTokenService.issueForUser(user, userAgent, ipAddress);
        return Optional.of(new AuthResult(pair.userId(), pair.accessToken(), pair.refreshToken()));
    }

    @Transactional
    public Optional<AuthResult> loginWithPin(String email, String pin, String userAgent, String ipAddress) {
        EmailDomainValidator.validateAllowed(email);
        String normalized = EmailDomainValidator.normalize(email);
        if (normalized == null || !isValidPin(pin)) {
            return Optional.empty();
        }
        User user = userRepository.findByEmail(normalized).orElse(null);
        if (user == null || !user.isAccountActive()) {
            return Optional.empty();
        }
        if (user.getPinHash() == null || user.getPinHash().isBlank()) {
            throw new IllegalStateException("Быстрый вход не настроен для этого аккаунта");
        }
        if (!passwordEncoder.matches(pin.trim(), user.getPinHash())) {
            return Optional.empty();
        }
        adminBootstrapService.promoteIfBootstrap(user);
        RefreshTokenService.TokenPair pair = refreshTokenService.issueForUser(user, userAgent, ipAddress);
        return Optional.of(new AuthResult(pair.userId(), pair.accessToken(), pair.refreshToken()));
    }

    @Transactional
    public void setPassword(UUID userId, String password) {
        validatePassword(password);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("Пользователь не найден"));
        if (!user.isAccountActive()) {
            throw new IllegalStateException("Аккаунт недоступен");
        }
        user.setPasswordHash(passwordEncoder.encode(password));
        userRepository.save(user);
    }

    @Transactional
    public void setPin(UUID userId, String pin) {
        if (!isValidPin(pin)) {
            throw new IllegalArgumentException("PIN должен состоять из 4 цифр");
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("Пользователь не найден"));
        if (!user.isAccountActive()) {
            throw new IllegalStateException("Аккаунт недоступен");
        }
        user.setPinHash(passwordEncoder.encode(pin.trim()));
        userRepository.save(user);
    }

    @Transactional
    public void clearPin(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("Пользователь не найден"));
        user.setPinHash(null);
        userRepository.save(user);
    }

    public Optional<String> devEmailCode(String email) {
        if (!exposeDevCodes) {
            return Optional.empty();
        }
        String normalized = EmailDomainValidator.normalize(email);
        if (normalized == null) {
            return Optional.empty();
        }
        return emailCodeRepository.findById(normalized).map(EmailRegistrationCode::getCode);
    }

    public static void validatePassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException(
                    "Пароль должен содержать не менее " + MIN_PASSWORD_LENGTH + " символов");
        }
        if (password.length() > 128) {
            throw new IllegalArgumentException("Пароль слишком длинный");
        }
    }

    public static boolean isValidPin(String pin) {
        return pin != null && pin.trim().matches("\\d{4}");
    }

    private String generateSmsCode() {
        if (smsStubCode != null && !smsStubCode.isBlank()) {
            return smsStubCode.trim();
        }
        return String.format("%06d", secureRandom.nextInt(1_000_000));
    }

    private String generateEmailCode() {
        return String.format("%06d", secureRandom.nextInt(1_000_000));
    }

    private void sendEmailCode(String toEmail, String code) {
        try {
            emailSender.sendVerificationCode(toEmail, code);
        } catch (EmailNotConfiguredException e) {
            throw e;
        } catch (EmailDeliveryException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new EmailDeliveryException("Не удалось отправить письмо на email. Попробуйте позже.", e);
        }
    }

    @Transactional
    public Optional<AuthResult> registerConfirm(String phone, String code,
                                                String firstName, String lastName, String email,
                                                LocalDate dateOfBirth,
                                                boolean childRegistration,
                                                boolean marketingConsent,
                                                String userAgent, String ipAddress) {
        if (phone == null || code == null) {
            return Optional.empty();
        }
        if (email != null && !email.isBlank()) {
            EmailDomainValidator.validateAllowed(email);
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

        String normalizedEmail = email != null && !email.isBlank()
                ? EmailDomainValidator.normalize(email) : null;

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
        } else if (normalizedEmail != null) {
            Optional<User> byEmail = userRepository.findByEmail(normalizedEmail);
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
                user = userRepository.save(buildNewUser(phone, firstName, lastName, normalizedEmail, dateOfBirth));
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

        if (ChildProfilePolicy.isChildAccount(user) || childRegistration) {
            consentService.acceptChildRegistrationConsents(user.getId(), ipAddress, userAgent);
        } else {
            consentService.acceptAdultRegistrationConsents(user.getId(), marketingConsent, ipAddress, userAgent);
        }

        adminBootstrapService.promoteIfBootstrap(user);

        RefreshTokenService.TokenPair pair = refreshTokenService.issueForUser(user, userAgent, ipAddress);
        return Optional.of(new AuthResult(pair.userId(), pair.accessToken(), pair.refreshToken()));
    }

    /** Вход существующего пользователя по SMS-коду (без повторной регистрации). */
    @Transactional
    public Optional<AuthResult> loginConfirm(String phone, String code, String userAgent, String ipAddress) {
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
        if (user == null || !user.isAccountActive()) {
            return Optional.empty();
        }

        adminBootstrapService.promoteIfBootstrap(user);

        RefreshTokenService.TokenPair pair = refreshTokenService.issueForUser(user, userAgent, ipAddress);
        return Optional.of(new AuthResult(pair.userId(), pair.accessToken(), pair.refreshToken()));
    }

    public record AuthResult(UUID userId, String accessToken, String refreshToken) {}

    private static void applyRegistrationNames(User user, String firstName, String lastName) {
        if (firstName != null && !firstName.isBlank()) {
            user.setFirstName(firstName.trim());
        }
        if (lastName != null && !lastName.isBlank()) {
            user.setLastName(lastName.trim());
        } else {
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
                .balanceRub(BigDecimal.ZERO)
                .build();
    }

    private static User buildNewEmailUser(String email, String firstName, String lastName, LocalDate dateOfBirth) {
        Instant now = Instant.now();
        return User.builder()
                .email(email)
                .emailVerified(true)
                .emailVerifiedAt(now)
                .firstName(trimOrNull(firstName))
                .lastName(trimOrNull(lastName))
                .dateOfBirth(dateOfBirth)
                .verificationStatus("not_verified")
                .verificationLevel(1)
                .registeredAt(now)
                .role("USER")
                .balanceRub(BigDecimal.ZERO)
                .build();
    }

    private static String trimOrNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return s.trim();
    }
}
