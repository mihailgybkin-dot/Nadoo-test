package com.solvehelp.platform.service.staff;

import com.solvehelp.platform.config.StaffProperties;
import com.solvehelp.platform.domain.StaffAccount;
import com.solvehelp.platform.domain.StaffSession;
import com.solvehelp.platform.repository.StaffAccountRepository;
import com.solvehelp.platform.repository.StaffSessionRepository;
import com.solvehelp.platform.security.JwtUtil;
import com.solvehelp.platform.security.StaffPermissions;
import com.solvehelp.platform.security.StaffRoles;
import com.solvehelp.platform.service.AdminAuditService;
import com.solvehelp.platform.service.SecurityEventService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Вход сотрудников админ-панели. Не связан с пользовательским AuthService / VK ID.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StaffAuthService {

    public static final String LOGIN_PATH = "/staff/auth/login";
    private static final String GENERIC_LOGIN_ERROR = "Неверный email или пароль";
    private static final int UNKNOWN_EMAIL_CACHE_LIMIT = 10_000;

    private final StaffAccountRepository staffAccountRepository;
    private final StaffSessionRepository staffSessionRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final StaffProperties staffProperties;
    private final AdminAuditService adminAuditService;
    private final SecurityEventService securityEventService;

    /** Счётчики неудач для несуществующих email — та же политика блокировки, чтобы не выдавать существование. */
    private final Map<String, UnknownAttempts> unknownAttempts = new ConcurrentHashMap<>();
    private volatile String dummyHash;

    public record LoginResult(StaffAccount staff,
                              String accessToken,
                              String refreshToken,
                              long expiresInSeconds,
                              String passwordChangeReason) {}

    public record TokenPair(String accessToken, String refreshToken, long expiresInSeconds) {}

    private static final class UnknownAttempts {
        int count;
        Instant lockedUntil;
    }

    // ---------------------------------------------------------------- login

    @Transactional(noRollbackFor = StaffAccessException.class)
    public LoginResult login(String rawEmail, String password, String ip, String userAgent) {
        String email = StaffViews.normalizeEmail(rawEmail);
        if (email.isEmpty() || password == null || password.isEmpty()) {
            throw invalidCredentials();
        }
        Instant now = Instant.now();
        StaffAccount staff = staffAccountRepository.findByEmail(email).orElse(null);

        if (staff == null) {
            if (isUnknownLocked(email, now)) {
                throw locked();
            }
            passwordEncoder.matches(password, dummyHash());
            noteUnknownFailure(email, now, ip, userAgent);
            throw invalidCredentials();
        }
        if (staff.isLocked(now)) {
            throw locked();
        }

        boolean permanentOk = staff.getPasswordHash() != null
                && passwordEncoder.matches(password, staff.getPasswordHash());
        boolean inviteOk = !permanentOk && staff.getInvitePasswordHash() != null
                && passwordEncoder.matches(password, staff.getInvitePasswordHash());

        if (!permanentOk && !inviteOk) {
            registerFailure(staff, now, ip, userAgent);
            throw invalidCredentials();
        }
        if (staff.isDisabled()) {
            throw new StaffAccessException(HttpStatus.FORBIDDEN, "staff_disabled",
                    "Доступ отключён. Обратитесь к владельцу платформы.");
        }

        if (inviteOk) {
            boolean pendingStatus = StaffAccount.STATUS_INVITED.equals(staff.getStatus())
                    || StaffAccount.STATUS_EMAIL_FAILED.equals(staff.getStatus())
                    || StaffAccount.STATUS_ACTIVE.equals(staff.getStatus());
            if (!pendingStatus || !staff.isInviteValid(now)) {
                if (!StaffAccount.STATUS_ACTIVE.equals(staff.getStatus())) {
                    staff.setStatus(StaffAccount.STATUS_INVITE_EXPIRED);
                    staffAccountRepository.save(staff);
                }
                throw new StaffAccessException(HttpStatus.UNAUTHORIZED, "invite_expired",
                        "Срок действия одноразового пароля истёк. Попросите отправить приглашение ещё раз.");
            }
            staff.setMustChangePassword(true);
        } else if (!staff.isActive()) {
            throw invalidCredentials();
        }

        boolean firstLogin = staff.getLastLoginAt() == null;
        staff.setFailedLoginCount(0);
        staff.setLockedUntil(null);
        staff.setLastLoginAt(now);
        staffAccountRepository.save(staff);

        TokenPair tokens = openSession(staff, now);
        if (firstLogin) {
            adminAuditService.log(staff.getId(), "staff_first_login", null, null, null, null,
                    "{\"staff_id\":\"" + staff.getId() + "\"}");
        }
        String reason = StaffPasswordPolicy.changeRequiredReason(staff, now, staffProperties.getPasswordMaxAgeDays());
        return new LoginResult(staff, tokens.accessToken(), tokens.refreshToken(), tokens.expiresInSeconds(), reason);
    }

    private void registerFailure(StaffAccount staff, Instant now, String ip, String userAgent) {
        int next = staff.getFailedLoginCount() + 1;
        if (next >= staffProperties.getMaxFailedLogins()) {
            staff.setFailedLoginCount(0);
            staff.setLockedUntil(now.plus(Duration.ofMinutes(staffProperties.getLockMinutes())));
            staffAccountRepository.save(staff);
            adminAuditService.log(staff.getId(), "staff_login_locked", null, null, null,
                    "Блокировка входа на " + staffProperties.getLockMinutes() + " мин после "
                            + staffProperties.getMaxFailedLogins() + " неудачных попыток",
                    "{\"staff_id\":\"" + staff.getId() + "\",\"failed_attempts\":" + next
                            + ",\"ip\":\"" + StaffViews.jsonEsc(ip) + "\"}");
            safeReportLockout(staff.getEmail(), ip, userAgent);
            return;
        }
        staff.setFailedLoginCount(next);
        staffAccountRepository.save(staff);
        safeReportFailure(staff.getEmail(), ip, userAgent);
    }

    private boolean isUnknownLocked(String email, Instant now) {
        UnknownAttempts a = unknownAttempts.get(email);
        if (a == null) {
            return false;
        }
        synchronized (a) {
            return a.lockedUntil != null && a.lockedUntil.isAfter(now);
        }
    }

    private void noteUnknownFailure(String email, Instant now, String ip, String userAgent) {
        if (unknownAttempts.size() > UNKNOWN_EMAIL_CACHE_LIMIT) {
            unknownAttempts.entrySet().removeIf(e -> e.getValue().lockedUntil == null
                    || !e.getValue().lockedUntil.isAfter(now));
        }
        UnknownAttempts a = unknownAttempts.computeIfAbsent(email, k -> new UnknownAttempts());
        boolean lockedNow;
        synchronized (a) {
            a.count++;
            lockedNow = a.count >= staffProperties.getMaxFailedLogins();
            if (lockedNow) {
                a.count = 0;
                a.lockedUntil = now.plus(Duration.ofMinutes(staffProperties.getLockMinutes()));
            }
        }
        if (lockedNow) {
            safeReportLockout(email, ip, userAgent);
        } else {
            safeReportFailure(email, ip, userAgent);
        }
    }

    private void safeReportFailure(String email, String ip, String userAgent) {
        try {
            securityEventService.reportAuthFailure("staff", email, ip, userAgent, LOGIN_PATH);
        } catch (Exception e) {
            log.debug("staff auth failure telemetry skipped: {}", e.getMessage());
        }
    }

    private void safeReportLockout(String email, String ip, String userAgent) {
        try {
            securityEventService.reportAuthLockout("staff", email, ip, userAgent, LOGIN_PATH);
        } catch (Exception e) {
            log.debug("staff lockout telemetry skipped: {}", e.getMessage());
        }
    }

    private String dummyHash() {
        String h = dummyHash;
        if (h == null) {
            h = passwordEncoder.encode(UUID.randomUUID().toString());
            dummyHash = h;
        }
        return h;
    }

    // ---------------------------------------------------------------- sessions

    private TokenPair openSession(StaffAccount staff, Instant now) {
        StaffSession session = staffSessionRepository.save(StaffSession.builder()
                .staffId(staff.getId())
                .refreshTokenHash(sha256Hex(UUID.randomUUID().toString()))
                .expiresAt(now.plus(idle()))
                .createdAt(now)
                .build());
        return issueTokens(staff, session, now);
    }

    private TokenPair issueTokens(StaffAccount staff, StaffSession session, Instant now) {
        long accessTtlMs = idle().toMillis();
        long refreshTtlMs = Duration.ofDays(staffProperties.getRefreshTtlDays()).toMillis();
        String access = jwtUtil.generateStaffAccessToken(staff.getId(), session.getId(), staff.getRole(), accessTtlMs);
        String refresh = jwtUtil.generateStaffRefreshToken(staff.getId(), session.getId(), staff.getRole(), refreshTtlMs);
        session.setRefreshTokenHash(sha256Hex(refresh));
        session.setExpiresAt(now.plus(idle()));
        staffSessionRepository.save(session);
        return new TokenPair(access, refresh, accessTtlMs / 1000);
    }

    /** Ротация refresh-токена. Повторное использование старого токена закрывает сессию. */
    @Transactional(noRollbackFor = StaffAccessException.class)
    public TokenPair refresh(String rawRefresh) {
        if (rawRefresh == null || rawRefresh.isBlank()) {
            throw invalidRefresh();
        }
        String token = rawRefresh.trim();
        JwtUtil.StaffClaims claims;
        try {
            claims = jwtUtil.parseStaffRefreshToken(token);
        } catch (Exception e) {
            throw invalidRefresh();
        }
        Instant now = Instant.now();
        StaffSession session = staffSessionRepository.findById(claims.sessionId()).orElse(null);
        if (session == null || !session.isActive(now) || !claims.staffId().equals(session.getStaffId())) {
            throw invalidRefresh();
        }
        if (!constantTimeEquals(session.getRefreshTokenHash(), sha256Hex(token))) {
            session.setRevokedAt(now);
            staffSessionRepository.save(session);
            throw invalidRefresh();
        }
        StaffAccount staff = staffAccountRepository.findById(claims.staffId()).orElse(null);
        if (staff == null || staff.isDisabled() || StaffAccount.STATUS_INVITE_EXPIRED.equals(staff.getStatus())) {
            session.setRevokedAt(now);
            staffSessionRepository.save(session);
            throw invalidRefresh();
        }
        return issueTokens(staff, session, now);
    }

    @Transactional
    public void logout(UUID staffId, UUID sessionId, String rawRefresh) {
        Instant now = Instant.now();
        if (sessionId != null) {
            revokeIfOwned(staffId, sessionId, now);
        }
        if (rawRefresh != null && !rawRefresh.isBlank()) {
            try {
                JwtUtil.StaffClaims claims = jwtUtil.parseStaffRefreshToken(rawRefresh.trim());
                revokeIfOwned(staffId, claims.sessionId(), now);
            } catch (Exception ignored) {
                /* просроченный/чужой refresh — нечего отзывать */
            }
        }
    }

    private void revokeIfOwned(UUID staffId, UUID sessionId, Instant now) {
        staffSessionRepository.findById(sessionId)
                .filter(s -> staffId == null || staffId.equals(s.getStaffId()))
                .filter(s -> s.getRevokedAt() == null)
                .ifPresent(s -> {
                    s.setRevokedAt(now);
                    staffSessionRepository.save(s);
                });
    }

    // ---------------------------------------------------------------- passwords

    /** Первичная установка пароля после одноразового или смена устаревшего (90 дней). */
    @Transactional
    public void setPassword(UUID staffId, UUID sessionId, String newPassword) {
        StaffAccount staff = loadForSelf(staffId);
        Instant now = Instant.now();
        String reason = StaffPasswordPolicy.changeRequiredReason(staff, now, staffProperties.getPasswordMaxAgeDays());
        if (reason == null && staff.isActive()) {
            throw new StaffAccessException(HttpStatus.CONFLICT, "password_change_not_required",
                    "Смена пароля не требуется. Используйте смену пароля с указанием текущего.");
        }
        validateNewPassword(staff, newPassword);
        applyNewPassword(staff, newPassword, now);
        staffSessionRepository.revokeOthersForStaff(staff.getId(), sessionId != null ? sessionId : new UUID(0, 0), now);
        adminAuditService.log(staff.getId(), "staff_password_set", null, null, null, null,
                "{\"staff_id\":\"" + staff.getId() + "\",\"reason\":\"" + (reason != null ? reason : "invite") + "\"}");
    }

    @Transactional
    public void changePassword(UUID staffId, UUID sessionId, String currentPassword, String newPassword) {
        StaffAccount staff = loadForSelf(staffId);
        if (!staff.isActive() || staff.getPasswordHash() == null) {
            throw new StaffAccessException(HttpStatus.FORBIDDEN, "password_change_required",
                    "Сначала задайте свой пароль");
        }
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, staff.getPasswordHash())) {
            throw new StaffAccessException(HttpStatus.BAD_REQUEST, "wrong_current_password",
                    "Текущий пароль указан неверно");
        }
        validateNewPassword(staff, newPassword);
        Instant now = Instant.now();
        applyNewPassword(staff, newPassword, now);
        staffSessionRepository.revokeOthersForStaff(staff.getId(), sessionId != null ? sessionId : new UUID(0, 0), now);
        adminAuditService.log(staff.getId(), "staff_password_change", null, null, null, null,
                "{\"staff_id\":\"" + staff.getId() + "\"}");
    }

    private void validateNewPassword(StaffAccount staff, String newPassword) {
        String err = StaffPasswordPolicy.validate(newPassword);
        if (err != null) {
            throw new StaffAccessException(HttpStatus.BAD_REQUEST, "weak_password", err);
        }
        if (staff.getInvitePasswordHash() != null && passwordEncoder.matches(newPassword, staff.getInvitePasswordHash())) {
            throw new StaffAccessException(HttpStatus.BAD_REQUEST, "same_as_invite",
                    "Новый пароль не должен совпадать с одноразовым");
        }
        if (staff.getPasswordHash() != null && passwordEncoder.matches(newPassword, staff.getPasswordHash())) {
            throw new StaffAccessException(HttpStatus.BAD_REQUEST, "same_as_current",
                    "Новый пароль должен отличаться от текущего");
        }
    }

    private void applyNewPassword(StaffAccount staff, String newPassword, Instant now) {
        staff.setPasswordHash(passwordEncoder.encode(newPassword));
        staff.setPasswordChangedAt(now);
        staff.setMustChangePassword(false);
        staff.setInvitePasswordHash(null);
        staff.setInviteExpiresAt(null);
        // Иначе после смены пароля при активной блокировке вход с новым паролем всё равно отказывает.
        staff.setFailedLoginCount(0);
        staff.setLockedUntil(null);
        if (!staff.isDisabled()) {
            staff.setStatus(StaffAccount.STATUS_ACTIVE);
        }
        staffAccountRepository.save(staff);
    }

    private StaffAccount loadForSelf(UUID staffId) {
        StaffAccount staff = staffId != null ? staffAccountRepository.findById(staffId).orElse(null) : null;
        if (staff == null) {
            throw new StaffAccessException(HttpStatus.UNAUTHORIZED, "unauthorized", "Требуется авторизация");
        }
        if (staff.isDisabled()) {
            throw new StaffAccessException(HttpStatus.FORBIDDEN, "staff_disabled", "Доступ отключён");
        }
        return staff;
    }

    // ---------------------------------------------------------------- profile

    @Transactional(readOnly = true)
    public Map<String, Object> me(UUID staffId) {
        StaffAccount staff = loadForSelf(staffId);
        return profile(staff);
    }

    public Map<String, Object> profile(StaffAccount staff) {
        Instant now = Instant.now();
        String reason = StaffPasswordPolicy.changeRequiredReason(staff, now, staffProperties.getPasswordMaxAgeDays());
        boolean pending = reason != null || !staff.isActive();
        String status = StaffViews.effectiveStatus(staff, now);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", staff.getId().toString());
        m.put("email", staff.getEmail());
        m.put("display_name", staff.getDisplayName());
        m.put("role", staff.getRole());
        m.put("role_label", StaffRoles.label(staff.getRole()));
        m.put("status", status);
        m.put("status_label", StaffViews.statusLabel(status));
        m.put("password_change_required", pending);
        m.put("password_change_reason", pending ? (reason != null ? reason : StaffPasswordPolicy.REASON_INVITE) : null);
        m.put("password_expires_at", StaffViews.iso(
                StaffPasswordPolicy.passwordExpiresAt(staff, staffProperties.getPasswordMaxAgeDays())));
        m.put("last_login_at", StaffViews.iso(staff.getLastLoginAt()));
        // Пока пароль не задан — разделы закрыты, фронт показывает только экран смены пароля.
        m.put("sections", pending ? List.of() : StaffPermissions.sectionsOf(staff.getRole()));
        m.put("permissions", pending ? List.of()
                : StaffPermissions.permissionsOf(staff.getRole()).stream().map(Enum::name).sorted().toList());
        m.put("assignable_roles", pending ? List.of() : StaffPermissions.assignableRoles(staff.getRole()));
        return m;
    }

    // ---------------------------------------------------------------- helpers

    private Duration idle() {
        return Duration.ofHours(staffProperties.getSessionIdleHours());
    }

    private static StaffAccessException invalidCredentials() {
        return new StaffAccessException(HttpStatus.UNAUTHORIZED, "invalid_credentials", GENERIC_LOGIN_ERROR);
    }

    private StaffAccessException locked() {
        return new StaffAccessException(HttpStatus.TOO_MANY_REQUESTS, "login_locked",
                "Слишком много неудачных попыток. Попробуйте через " + staffProperties.getLockMinutes() + " минут.");
    }

    private static StaffAccessException invalidRefresh() {
        return new StaffAccessException(HttpStatus.UNAUTHORIZED, "invalid_refresh",
                "Сессия истекла. Войдите снова.");
    }

    static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
