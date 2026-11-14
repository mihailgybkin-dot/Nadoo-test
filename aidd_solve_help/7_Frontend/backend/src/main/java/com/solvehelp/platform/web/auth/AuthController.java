package com.solvehelp.platform.web.auth;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.solvehelp.platform.security.AuthAttemptGuard;
import com.solvehelp.platform.security.RateLimitFilter;
import com.solvehelp.platform.service.AuthService;
import com.solvehelp.platform.service.EmailDeliveryException;
import com.solvehelp.platform.service.EmailNotConfiguredException;
import com.solvehelp.platform.service.RefreshTokenService;
import com.solvehelp.platform.service.SecurityEventService;
import com.solvehelp.platform.service.SmsNotConfiguredException;
import com.solvehelp.platform.service.VkIdAuthService;
import com.solvehelp.platform.util.EmailDomainValidator;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final String SMS_DISABLED_MESSAGE =
            "Регистрация по SMS временно недоступна. Используйте email.";

    private final AuthService authService;
    private final RefreshTokenService refreshTokenService;
    private final VkIdAuthService vkIdAuthService;
    private final AuthAttemptGuard authAttemptGuard;
    private final SecurityEventService securityEventService;

    @Value("${app.auth.sms-enabled:false}")
    private boolean smsAuthEnabled;

    @PostMapping("/register-request")
    public ResponseEntity<?> registerRequest(@Valid @RequestBody RegisterRequestDto dto) {
        if (!smsAuthEnabled) {
            return ResponseEntity.status(503).body(Map.of("message", SMS_DISABLED_MESSAGE));
        }
        try {
            return authService.registerRequest(dto.phone())
                    .map(expiresIn -> {
                        boolean exists = authService.isRegisteredPhone(dto.phone());
                        return ResponseEntity.ok(Map.of(
                                "expires_in", expiresIn,
                                "already_registered", exists));
                    })
                    .orElse(ResponseEntity.badRequest().build());
        } catch (SmsNotConfiguredException e) {
            return ResponseEntity.status(503).body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/login-request")
    public ResponseEntity<?> loginRequest(@Valid @RequestBody LoginRequestDto dto) {
        if (!smsAuthEnabled) {
            return ResponseEntity.status(503).body(Map.of("message", SMS_DISABLED_MESSAGE));
        }
        try {
            if (!authService.isRegisteredPhone(dto.phone())) {
                return ResponseEntity.status(404).body(Map.of(
                        "message", "Аккаунт с этим номером не найден. Пройдите регистрацию."));
            }
            return authService.registerRequest(dto.phone())
                    .map(expiresIn -> ResponseEntity.ok(Map.of("expires_in", expiresIn)))
                    .orElse(ResponseEntity.badRequest().build());
        } catch (SmsNotConfiguredException e) {
            return ResponseEntity.status(503).body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/register-email-request")
    public ResponseEntity<?> registerEmailRequest(@Valid @RequestBody RegisterEmailRequestDto dto) {
        try {
            LocalDate dob = parseDateOfBirth(dto.dateOfBirth());
            boolean exists = authService.isRegisteredEmail(dto.email());
            if (exists) {
                return ResponseEntity.ok(Map.of(
                        "expires_in", 0,
                        "already_registered", true,
                        "has_password", authService.hasPassword(dto.email()),
                        "has_pin", authService.hasPin(dto.email())));
            }
            return authService.registerEmailRequest(
                            dto.email(),
                            dto.firstName(),
                            dto.lastName(),
                            dob,
                            dto.isChild(),
                            dto.password())
                    .map(expiresIn -> {
                        Map<String, Object> resp = new java.util.HashMap<>(Map.of(
                                "expires_in", expiresIn,
                                "already_registered", false));
                        authService.devEmailCode(dto.email()).ifPresent(c -> resp.put("dev_code", c));
                        return ResponseEntity.ok(resp);
                    })
                    .orElse(ResponseEntity.badRequest().build());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        } catch (EmailNotConfiguredException | EmailDeliveryException e) {
            return ResponseEntity.status(503).body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/login-email-request")
    public ResponseEntity<?> loginEmailRequest(@Valid @RequestBody LoginEmailRequestDto dto) {
        try {
            if (!authService.isRegisteredEmail(dto.email())) {
                return ResponseEntity.status(404).body(Map.of(
                        "message", "Аккаунт с этим email не найден. Пройдите регистрацию."));
            }
            return authService.loginEmailRequest(dto.email())
                    .map(expiresIn -> {
                        Map<String, Object> resp = new java.util.HashMap<>(Map.of("expires_in", expiresIn));
                        authService.devEmailCode(dto.email()).ifPresent(c -> resp.put("dev_code", c));
                        return ResponseEntity.ok(resp);
                    })
                    .orElse(ResponseEntity.badRequest().build());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        } catch (EmailNotConfiguredException | EmailDeliveryException e) {
            return ResponseEntity.status(503).body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/login-password")
    public ResponseEntity<?> loginPassword(@Valid @RequestBody LoginPasswordDto dto,
                                           HttpServletRequest request) {
        String ip = RateLimitFilter.clientKey(request);
        String bucket = "pwd:" + safeId(dto.email()) + ":" + ip;
        try {
            authAttemptGuard.checkNotLocked(bucket);
            if (!authService.isRegisteredEmail(dto.email())) {
                noteAuthFailure(bucket, "password", dto.email(), ip, request, "/auth/login-password");
                return ResponseEntity.status(404).body(Map.of(
                        "message", "Аккаунт с этим email не найден. Пройдите регистрацию."));
            }
            Optional<AuthService.AuthResult> result = authService.loginWithPassword(
                    dto.email(),
                    dto.password(),
                    request.getHeader("User-Agent"),
                    ip);
            if (result.isEmpty()) {
                noteAuthFailure(bucket, "password", dto.email(), ip, request, "/auth/login-password");
                return ResponseEntity.badRequest().body(Map.of(
                        "message", "Неверный email или пароль"));
            }
            authAttemptGuard.recordSuccess(bucket);
            AuthService.AuthResult r = result.get();
            return ResponseEntity.ok(Map.of(
                    "user_id", r.userId().toString(),
                    "access_token", r.accessToken(),
                    "refresh_token", r.refreshToken(),
                    "has_pin", authService.hasPin(dto.email())));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(Map.of(
                    "message", e.getReason() != null ? e.getReason() : "Слишком много попыток"));
        } catch (IllegalStateException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/login-pin")
    public ResponseEntity<?> loginPin(@Valid @RequestBody LoginPinDto dto,
                                      HttpServletRequest request) {
        String ip = RateLimitFilter.clientKey(request);
        String bucket = "pin:" + safeId(dto.email()) + ":" + ip;
        try {
            authAttemptGuard.checkNotLocked(bucket);
            Optional<AuthService.AuthResult> result = authService.loginWithPin(
                    dto.email(),
                    dto.pin(),
                    request.getHeader("User-Agent"),
                    ip);
            if (result.isEmpty()) {
                noteAuthFailure(bucket, "pin", dto.email(), ip, request, "/auth/login-pin");
                return ResponseEntity.badRequest().body(Map.of(
                        "message", "Неверный PIN или email"));
            }
            authAttemptGuard.recordSuccess(bucket);
            AuthService.AuthResult r = result.get();
            return ResponseEntity.ok(Map.of(
                    "user_id", r.userId().toString(),
                    "access_token", r.accessToken(),
                    "refresh_token", r.refreshToken()));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(Map.of(
                    "message", e.getReason() != null ? e.getReason() : "Слишком много попыток"));
        } catch (IllegalStateException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/forgot-password-request")
    public ResponseEntity<?> forgotPasswordRequest(@Valid @RequestBody LoginEmailRequestDto dto) {
        try {
            if (!authService.isRegisteredEmail(dto.email())) {
                return ResponseEntity.status(404).body(Map.of(
                        "message", "Аккаунт с этим email не найден."));
            }
            return authService.forgotPasswordRequest(dto.email())
                    .map(expiresIn -> {
                        Map<String, Object> resp = new java.util.HashMap<>(Map.of("expires_in", expiresIn));
                        authService.devEmailCode(dto.email()).ifPresent(c -> resp.put("dev_code", c));
                        return ResponseEntity.ok(resp);
                    })
                    .orElse(ResponseEntity.badRequest().build());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        } catch (EmailNotConfiguredException | EmailDeliveryException e) {
            return ResponseEntity.status(503).body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/forgot-password-confirm")
    public ResponseEntity<?> forgotPasswordConfirm(@Valid @RequestBody LoginEmailConfirmDto dto,
                                                   HttpServletRequest request) {
        return authService.forgotPasswordConfirm(
                        dto.email(),
                        dto.code(),
                        request.getHeader("User-Agent"),
                        request.getRemoteAddr())
                .map(r -> {
                    Map<String, Object> body = new java.util.HashMap<>();
                    body.put("user_id", r.userId().toString());
                    body.put("access_token", r.accessToken());
                    body.put("refresh_token", r.refreshToken());
                    body.put("password_setup_required", true);
                    return ResponseEntity.ok(body);
                })
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "message", "Неверный или истёкший код")));
    }

    @PostMapping("/set-password")
    public ResponseEntity<?> setPassword(@Valid @RequestBody SetPasswordDto dto,
                                         @AuthenticationPrincipal UUID userId) {
        if (userId == null) {
            return ResponseEntity.status(401).body(Map.of("message", "Требуется авторизация"));
        }
        try {
            authService.setPassword(userId, dto.password());
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/pin/set")
    public ResponseEntity<?> setPin(@Valid @RequestBody SetPinDto dto,
                                    @AuthenticationPrincipal UUID userId) {
        if (userId == null) {
            return ResponseEntity.status(401).body(Map.of("message", "Требуется авторизация"));
        }
        try {
            authService.setPin(userId, dto.pin());
            return ResponseEntity.ok(Map.of("ok", true, "has_pin", true));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/pin/clear")
    public ResponseEntity<?> clearPin(@AuthenticationPrincipal UUID userId) {
        if (userId == null) {
            return ResponseEntity.status(401).body(Map.of("message", "Требуется авторизация"));
        }
        try {
            authService.clearPin(userId);
            return ResponseEntity.ok(Map.of("ok", true, "has_pin", false));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/login-confirm")
    public ResponseEntity<?> loginConfirm(@Valid @RequestBody LoginConfirmDto dto,
                                          HttpServletRequest request) {
        String ip = RateLimitFilter.clientKey(request);
        String bucket = "sms:" + safeId(dto.phone()) + ":" + ip;
        try {
            authAttemptGuard.checkNotLocked(bucket);
            Optional<AuthService.AuthResult> result = authService.loginConfirm(
                    dto.phone(),
                    dto.code(),
                    request.getHeader("User-Agent"),
                    ip);
            if (result.isEmpty()) {
                noteAuthFailure(bucket, "sms", dto.phone(), ip, request, "/auth/login-confirm");
                return ResponseEntity.badRequest().body(Map.of(
                        "message", "Неверный код или аккаунт не найден"));
            }
            authAttemptGuard.recordSuccess(bucket);
            AuthService.AuthResult r = result.get();
            return ResponseEntity.ok(Map.of(
                    "user_id", r.userId().toString(),
                    "access_token", r.accessToken(),
                    "refresh_token", r.refreshToken()));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(Map.of(
                    "message", e.getReason() != null ? e.getReason() : "Слишком много попыток"));
        }
    }

    @PostMapping("/login-email-confirm")
    public ResponseEntity<?> loginEmailConfirm(@Valid @RequestBody LoginEmailConfirmDto dto,
                                               HttpServletRequest request) {
        String ip = RateLimitFilter.clientKey(request);
        String bucket = "ecode:" + safeId(dto.email()) + ":" + ip;
        try {
            authAttemptGuard.checkNotLocked(bucket);
            Optional<AuthService.AuthResult> result = authService.loginEmailConfirm(
                    dto.email(),
                    dto.code(),
                    request.getHeader("User-Agent"),
                    ip);
            if (result.isEmpty()) {
                noteAuthFailure(bucket, "email-code", dto.email(), ip, request, "/auth/login-email-confirm");
                return ResponseEntity.badRequest().body(Map.of(
                        "message", "Неверный код или аккаунт не найден"));
            }
            authAttemptGuard.recordSuccess(bucket);
            AuthService.AuthResult r = result.get();
            return ResponseEntity.ok(Map.of(
                    "user_id", r.userId().toString(),
                    "access_token", r.accessToken(),
                    "refresh_token", r.refreshToken()));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(Map.of(
                    "message", e.getReason() != null ? e.getReason() : "Слишком много попыток"));
        }
    }

    @PostMapping("/register-confirm")
    public ResponseEntity<?> registerConfirm(@Valid @RequestBody RegisterConfirmDto dto,
                                             HttpServletRequest request) {
        try {
            LocalDate dob = parseDateOfBirth(dto.dateOfBirth());
            boolean childRegistration = Boolean.TRUE.equals(dto.isChild());
            ResponseEntity<?> consentError = validateRegistrationConsents(dto.consents(), childRegistration);
            if (consentError != null) {
                return consentError;
            }
            boolean marketing = Boolean.TRUE.equals(dto.consents().marketing());
            return authService.registerConfirm(
                            dto.phone(),
                            dto.code(),
                            dto.firstName(),
                            dto.lastName(),
                            dto.email(),
                            dob,
                            childRegistration,
                            marketing,
                            request.getHeader("User-Agent"),
                            request.getRemoteAddr())
                    .map(r -> ResponseEntity.ok(Map.of(
                            "user_id", r.userId().toString(),
                            "access_token", r.accessToken(),
                            "refresh_token", r.refreshToken())))
                    .orElse(ResponseEntity.badRequest().body(Map.of("message", "Неверный или истёкший код подтверждения")));
        } catch (IllegalStateException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/register-email-confirm")
    public ResponseEntity<?> registerEmailConfirm(@Valid @RequestBody RegisterEmailConfirmDto dto,
                                                  HttpServletRequest request) {
        try {
            LocalDate dob = parseDateOfBirth(dto.dateOfBirth());
            boolean childRegistration = Boolean.TRUE.equals(dto.isChild());
            ResponseEntity<?> consentError = validateRegistrationConsents(dto.consents(), childRegistration);
            if (consentError != null) {
                return consentError;
            }
            boolean marketing = Boolean.TRUE.equals(dto.consents().marketing());
            return authService.registerEmailConfirm(
                            dto.email(),
                            dto.code(),
                            dto.firstName(),
                            dto.lastName(),
                            dob,
                            childRegistration,
                            marketing,
                            dto.password(),
                            request.getHeader("User-Agent"),
                            request.getRemoteAddr())
                    .map(r -> ResponseEntity.ok(Map.of(
                            "user_id", r.userId().toString(),
                            "access_token", r.accessToken(),
                            "refresh_token", r.refreshToken())))
                    .orElse(ResponseEntity.badRequest().body(Map.of("message", "Неверный или истёкший код подтверждения")));
        } catch (IllegalStateException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    /** Обмен refresh-токена на новую пару access+refresh (ротация). */
    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(@RequestBody Map<String, String> body, HttpServletRequest request) {
        String raw = body != null ? body.get("refresh_token") : null;
        return refreshTokenService.rotate(raw, request.getHeader("User-Agent"), request.getRemoteAddr())
                .map(p -> ResponseEntity.ok(Map.of(
                        "access_token", p.accessToken(),
                        "refresh_token", p.refreshToken())))
                .orElse(ResponseEntity.status(401).body(Map.of("message", "Недействительный refresh-токен")));
    }

    /**
     * Вход/регистрация через VK ID: фронт передаёт access_token, бэкенд валидирует через VK ID user_info
     * и выдаёт access_token/refresh_token платформы.
     */
    @PostMapping("/vk")
    public ResponseEntity<?> vkLogin(@Valid @RequestBody VkLoginDto dto, HttpServletRequest request) {
        return vkIdAuthService.loginWithAccessToken(
                        dto.accessToken(),
                        request.getHeader("User-Agent"),
                        request.getRemoteAddr())
                .map(r -> ResponseEntity.ok(Map.of(
                        "user_id", r.userId().toString(),
                        "access_token", r.accessToken(),
                        "refresh_token", r.refreshToken())))
                .orElse(ResponseEntity.badRequest().body(Map.of("message", "Не удалось войти через VK ID")));
    }

    /**
     * Обмен code VK ID на JWT платформы (обмен с id.vk.ru выполняется на сервере).
     */
    @PostMapping("/vk/exchange")
    public ResponseEntity<?> vkExchange(@Valid @RequestBody VkExchangeDto dto, HttpServletRequest request) {
        try {
            return vkIdAuthService.loginWithAuthorizationCode(
                            dto.code(),
                            dto.deviceId(),
                            dto.state(),
                            dto.redirectUri(),
                            dto.codeVerifier(),
                            request.getHeader("User-Agent"),
                            request.getRemoteAddr())
                    .map(r -> ResponseEntity.ok(Map.of(
                            "user_id", r.userId().toString(),
                            "access_token", r.accessToken(),
                            "refresh_token", r.refreshToken())))
                    .orElse(ResponseEntity.badRequest().body(Map.of("message", "Не удалось войти через VK ID")));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", e.getMessage() != null ? e.getMessage() : "Не удалось войти через VK ID"));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(503).body(Map.of(
                    "message", e.getMessage() != null ? e.getMessage() : "VK ID временно недоступен"));
        }
    }

    /** Отзыв refresh-токена (logout). */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@RequestBody(required = false) Map<String, String> body,
                                     @AuthenticationPrincipal UUID userId) {
        if (body != null && body.get("refresh_token") != null) {
            refreshTokenService.revoke(body.get("refresh_token"));
        }
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<?> validateRegistrationConsents(RegistrationConsentsDto consents,
                                                                  boolean childRegistration) {
        if (consents == null || !Boolean.TRUE.equals(consents.privacyRead())) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Подтвердите ознакомление с политикой конфиденциальности"));
        }
        if (!childRegistration) {
            if (!Boolean.TRUE.equals(consents.pdConsent())
                    || !Boolean.TRUE.equals(consents.offer())
                    || !Boolean.TRUE.equals(consents.rules())) {
                return ResponseEntity.badRequest().body(Map.of(
                        "message", "Подтвердите обязательные юридические согласия"));
            }
        }
        return null;
    }

    private static LocalDate parseDateOfBirth(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    public record RegisterRequestDto(
            @NotBlank String phone,
            String firstName,
            String lastName,
            String email,
            String dateOfBirth) {}

    public record LoginRequestDto(@NotBlank String phone) {}

    public record LoginConfirmDto(@NotBlank String phone, @NotBlank String code) {}

    public record RegisterEmailRequestDto(
            @NotBlank String email,
            @JsonProperty("firstName")
            @JsonAlias("first_name")
            String firstName,
            @JsonProperty("lastName")
            @JsonAlias("last_name")
            String lastName,
            String dateOfBirth,
            @JsonProperty("isChild")
            Boolean isChild,
            @NotBlank String password,
            RegistrationConsentsDto consents) {}

    public record LoginEmailRequestDto(@NotBlank String email) {}

    public record LoginEmailConfirmDto(@NotBlank String email, @NotBlank String code) {}

    public record LoginPasswordDto(@NotBlank String email, @NotBlank String password) {}

    public record LoginPinDto(@NotBlank String email, @NotBlank String pin) {}

    public record SetPasswordDto(@NotBlank String password) {}

    public record SetPinDto(@NotBlank String pin) {}

    public record RegisterConfirmDto(
            @NotBlank String phone,
            @NotBlank String code,
            @JsonProperty("firstName")
            @JsonAlias("first_name")
            String firstName,
            @JsonProperty("lastName")
            @JsonAlias("last_name")
            String lastName,
            String email,
            String dateOfBirth,
            @JsonProperty("isChild")
            Boolean isChild,
            RegistrationConsentsDto consents) {}

    public record RegisterEmailConfirmDto(
            @NotBlank String email,
            @NotBlank String code,
            @JsonProperty("firstName")
            @JsonAlias("first_name")
            String firstName,
            @JsonProperty("lastName")
            @JsonAlias("last_name")
            String lastName,
            String dateOfBirth,
            @JsonProperty("isChild")
            Boolean isChild,
            String password,
            RegistrationConsentsDto consents) {}

    public record RegistrationConsentsDto(
            @JsonProperty("privacy_read") Boolean privacyRead,
            @JsonProperty("pd_consent") Boolean pdConsent,
            Boolean offer,
            Boolean rules,
            Boolean marketing) {}

    public record VkLoginDto(
            @JsonProperty("access_token")
            @JsonAlias("accessToken")
            @NotBlank String accessToken
    ) {}

    public record VkExchangeDto(
            @NotBlank String code,
            @JsonProperty("device_id")
            @JsonAlias("deviceId")
            @NotBlank String deviceId,
            String state,
            @JsonProperty("redirect_uri")
            @JsonAlias("redirectUri")
            @NotBlank String redirectUri,
            @JsonProperty("code_verifier")
            @JsonAlias("codeVerifier")
            @NotBlank String codeVerifier
    ) {}

    private void noteAuthFailure(String bucket,
                                 String channel,
                                 String targetLogin,
                                 String ip,
                                 HttpServletRequest request,
                                 String path) {
        AuthAttemptGuard.FailureOutcome outcome = authAttemptGuard.recordFailure(bucket);
        String ua = request != null ? request.getHeader("User-Agent") : null;
        try {
            if (outcome == AuthAttemptGuard.FailureOutcome.LOCKED_NOW) {
                securityEventService.reportAuthLockout(channel, targetLogin, ip, ua, path);
            } else if (outcome == AuthAttemptGuard.FailureOutcome.ALREADY_LOCKED) {
                securityEventService.reportAuthLockout(channel, targetLogin, ip, ua, path);
            } else {
                securityEventService.reportAuthFailure(channel, targetLogin, ip, ua, path);
            }
        } catch (Exception ignored) {
            /* telemetry must not break auth */
        }
    }

    private static String safeId(String value) {
        if (value == null || value.isBlank()) {
            return "unknown";
        }
        return value.trim().toLowerCase();
    }
}
