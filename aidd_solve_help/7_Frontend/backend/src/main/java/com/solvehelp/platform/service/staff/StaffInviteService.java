package com.solvehelp.platform.service.staff;

import com.solvehelp.platform.config.StaffProperties;
import com.solvehelp.platform.domain.StaffAccount;
import com.solvehelp.platform.repository.StaffAccountRepository;
import com.solvehelp.platform.repository.StaffSessionRepository;
import com.solvehelp.platform.security.StaffPermissions;
import com.solvehelp.platform.security.StaffRoles;
import com.solvehelp.platform.service.AdminAuditService;
import com.solvehelp.platform.service.EmailSender;
import com.solvehelp.platform.service.SecurityEventService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Раздел «Сотрудники»: приглашения, роли, сброс пароля, отключение.
 * Одноразовый пароль существует в открытом виде только в памяти до отправки письма.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StaffInviteService {

    static final String INVITE_SUBJECT = "Авторизация и вход в админ-панель Nadoo";
    private static final String LOGO_URL = "https://nadoo.ru/assets/apple-touch-icon.png";
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final int DISPLAY_NAME_MAX = 120;

    private final StaffAccountRepository staffAccountRepository;
    private final StaffSessionRepository staffSessionRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailSender emailSender;
    private final StaffProperties staffProperties;
    private final AdminAuditService adminAuditService;
    private final SecurityEventService securityEventService;

    // ---------------------------------------------------------------- read

    @Transactional(readOnly = true)
    public Map<String, Object> list(UUID actorId, String role, String status, String query) {
        StaffAccount actor = requireActor(actorId, StaffPermissions.Permission.STAFF_VIEW);
        Instant now = Instant.now();
        String roleFilter = StaffRoles.normalize(role);
        String statusFilter = status != null && !status.isBlank() ? status.trim().toUpperCase(Locale.ROOT) : null;
        String q = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";

        List<StaffAccount> all = staffAccountRepository.findAllByOrderByCreatedAtDesc();
        Map<UUID, StaffAccount> byId = new HashMap<>();
        for (StaffAccount s : all) {
            byId.put(s.getId(), s);
        }
        List<Map<String, Object>> items = new ArrayList<>();
        all.stream()
                .sorted(Comparator.comparingInt((StaffAccount s) -> StaffRoles.ALL.indexOf(s.getRole()))
                        .thenComparing(StaffAccount::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .filter(s -> roleFilter == null || roleFilter.equals(s.getRole()))
                .filter(s -> statusFilter == null || statusFilter.equals(StaffViews.effectiveStatus(s, now)))
                .filter(s -> q.isEmpty()
                        || s.getEmail().contains(q)
                        || (s.getDisplayName() != null && s.getDisplayName().toLowerCase(Locale.ROOT).contains(q)))
                .forEach(s -> items.add(card(s, actor, byId, now)));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        out.put("assignable_roles", StaffPermissions.assignableRoles(actor.getRole()));
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> get(UUID actorId, UUID staffId) {
        StaffAccount actor = requireActor(actorId, StaffPermissions.Permission.STAFF_VIEW);
        StaffAccount target = requireTarget(staffId);
        return card(target, actor, null, Instant.now());
    }

    // ---------------------------------------------------------------- create / resend

    @Transactional
    public Map<String, Object> create(UUID actorId, String rawName, String rawEmail, String rawRole) {
        StaffAccount actor = requireActor(actorId, StaffPermissions.Permission.STAFF_MANAGE);
        String email = StaffViews.normalizeEmail(rawEmail);
        if (email.isEmpty() || email.length() > 255 || !EMAIL_PATTERN.matcher(email).matches()) {
            throw new StaffAccessException(HttpStatus.BAD_REQUEST, "invalid_email", "Укажите корректный email");
        }
        String name = rawName != null ? rawName.trim() : "";
        if (name.isEmpty()) {
            throw new StaffAccessException(HttpStatus.BAD_REQUEST, "name_required", "Укажите имя сотрудника");
        }
        if (name.length() > DISPLAY_NAME_MAX) {
            name = name.substring(0, DISPLAY_NAME_MAX);
        }
        String role = StaffRoles.normalize(rawRole);
        if (role == null) {
            throw new StaffAccessException(HttpStatus.BAD_REQUEST, "invalid_role", "Неизвестная роль");
        }
        if (!StaffPermissions.canAssignRole(actor.getRole(), role)) {
            throw new StaffAccessException(HttpStatus.FORBIDDEN, "role_not_allowed",
                    "Вы не можете выдать роль «" + StaffRoles.label(role) + "»");
        }
        StaffAccount existing = staffAccountRepository.findByEmail(email).orElse(null);
        if (existing != null) {
            throw new StaffAccessException(HttpStatus.CONFLICT, "staff_exists",
                    "Сотрудник с таким email уже есть",
                    Map.of("staff", card(existing, actor, null, Instant.now())));
        }

        Instant now = Instant.now();
        StaffAccount staff = staffAccountRepository.save(StaffAccount.builder()
                .email(email)
                .displayName(name)
                .role(role)
                .status(StaffAccount.STATUS_INVITED)
                .mustChangePassword(true)
                .invitedByStaffId(actor.getId())
                .invitedAt(now)
                .build());
        audit(actor, "staff_invite_create", staff, null,
                "{\"role\":\"" + role + "\"}");
        issueInviteAndSend(actor, staff, "staff_invite_sent", null);
        return card(staff, actor, null, Instant.now());
    }

    @Transactional
    public Map<String, Object> resendInvite(UUID actorId, UUID staffId) {
        StaffAccount actor = requireActor(actorId, StaffPermissions.Permission.STAFF_MANAGE);
        StaffAccount target = requireManageable(actor, staffId);
        Instant now = Instant.now();
        String st = StaffViews.effectiveStatus(target, now);
        if (StaffAccount.STATUS_ACTIVE.equals(st) || StaffAccount.STATUS_DISABLED.equals(st)) {
            throw new StaffAccessException(HttpStatus.CONFLICT, "invite_not_pending",
                    StaffAccount.STATUS_ACTIVE.equals(st)
                            ? "Сотрудник уже задал пароль. Используйте сброс пароля."
                            : "Доступ отключён. Сначала включите доступ.");
        }
        staffSessionRepository.revokeAllForStaff(target.getId(), now);
        target.setInvitedByStaffId(actor.getId());
        target.setInvitedAt(now);
        issueInviteAndSend(actor, target, "staff_invite_resend", null);
        return card(target, actor, null, Instant.now());
    }

    // ---------------------------------------------------------------- role / reset / disable / enable

    @Transactional
    public Map<String, Object> setRole(UUID actorId, UUID staffId, String rawRole) {
        StaffAccount actor = requireActor(actorId, StaffPermissions.Permission.STAFF_MANAGE);
        StaffAccount target = requireManageable(actor, staffId);
        String role = StaffRoles.normalize(rawRole);
        if (role == null) {
            throw new StaffAccessException(HttpStatus.BAD_REQUEST, "invalid_role", "Неизвестная роль");
        }
        if (!StaffPermissions.canAssignRole(actor.getRole(), role)) {
            throw new StaffAccessException(HttpStatus.FORBIDDEN, "role_not_allowed",
                    "Вы не можете выдать роль «" + StaffRoles.label(role) + "»");
        }
        String oldRole = target.getRole();
        if (!role.equals(oldRole)) {
            target.setRole(role);
            staffAccountRepository.save(target);
            audit(actor, "staff_set_role", target, StaffRoles.label(oldRole) + " → " + StaffRoles.label(role),
                    "{\"old_role\":\"" + oldRole + "\",\"new_role\":\"" + role + "\"}");
            reportCritical(actor, "staff_set_role",
                    "Смена роли сотрудника " + StaffViews.maskEmail(target.getEmail()) + ": " + oldRole + " → " + role);
        }
        return card(target, actor, null, Instant.now());
    }

    /** Новый одноразовый пароль; постоянный пароль и все сессии перестают действовать. */
    @Transactional
    public Map<String, Object> resetPassword(UUID actorId, UUID staffId) {
        StaffAccount actor = requireActor(actorId, StaffPermissions.Permission.STAFF_MANAGE);
        StaffAccount target = requireManageable(actor, staffId);
        if (target.isDisabled()) {
            throw new StaffAccessException(HttpStatus.CONFLICT, "staff_disabled",
                    "Доступ отключён. Сначала включите доступ.");
        }
        Instant now = Instant.now();
        staffSessionRepository.revokeAllForStaff(target.getId(), now);
        target.setPasswordHash(null);
        target.setPasswordChangedAt(null);
        target.setFailedLoginCount(0);
        target.setLockedUntil(null);
        issueInviteAndSend(actor, target, "staff_password_reset", null);
        return card(target, actor, null, Instant.now());
    }

    @Transactional
    public Map<String, Object> disable(UUID actorId, UUID staffId, String reason) {
        StaffAccount actor = requireActor(actorId, StaffPermissions.Permission.STAFF_MANAGE);
        StaffAccount target = requireManageable(actor, staffId);
        if (!target.isDisabled()) {
            Instant now = Instant.now();
            target.setStatus(StaffAccount.STATUS_DISABLED);
            target.setDisabledAt(now);
            staffAccountRepository.save(target);
            staffSessionRepository.revokeAllForStaff(target.getId(), now);
            audit(actor, "staff_disable", target, reason, null);
            reportCritical(actor, "staff_disable",
                    "Отключён доступ сотрудника " + StaffViews.maskEmail(target.getEmail()));
        }
        return card(target, actor, null, Instant.now());
    }

    @Transactional
    public Map<String, Object> enable(UUID actorId, UUID staffId) {
        StaffAccount actor = requireActor(actorId, StaffPermissions.Permission.STAFF_MANAGE);
        StaffAccount target = requireManageable(actor, staffId);
        if (target.isDisabled()) {
            Instant now = Instant.now();
            String next;
            if (target.getPasswordHash() != null && !target.isMustChangePassword()) {
                next = StaffAccount.STATUS_ACTIVE;
            } else if (target.isInviteValid(now)) {
                next = StaffAccount.STATUS_INVITED;
            } else {
                next = StaffAccount.STATUS_INVITE_EXPIRED;
            }
            target.setStatus(next);
            target.setDisabledAt(null);
            target.setFailedLoginCount(0);
            target.setLockedUntil(null);
            staffAccountRepository.save(target);
            audit(actor, "staff_enable", target, null, "{\"status\":\"" + next + "\"}");
        }
        return card(target, actor, null, Instant.now());
    }

    // ---------------------------------------------------------------- invite internals

    /**
     * Выпускает новый одноразовый пароль (старый сразу перестаёт действовать), сохраняет только хеш,
     * отправляет письмо. Статус: INVITED или EMAIL_FAILED.
     *
     * @param actor null — системное действие (миграция при старте)
     */
    @Transactional
    public void issueInviteAndSend(StaffAccount actor, StaffAccount staff, String auditAction, String reason) {
        Instant now = Instant.now();
        String oneTimePassword = StaffPasswordPolicy.generateInvitePassword();
        staff.setInvitePasswordHash(passwordEncoder.encode(oneTimePassword));
        staff.setInviteExpiresAt(now.plus(Duration.ofHours(staffProperties.getInviteTtlHours())));
        staff.setMustChangePassword(true);
        staff.setStatus(StaffAccount.STATUS_INVITED);
        staff.setDisabledAt(null);

        boolean sent;
        try {
            String plain = inviteText(staff, oneTimePassword);
            String html = inviteHtml(staff, oneTimePassword);
            emailSender.sendHtmlEmail(staff.getEmail(), INVITE_SUBJECT, plain, html);
            sent = true;
        } catch (Exception e) {
            sent = false;
            log.warn("Staff invite email failed for {}: {} — {}", StaffViews.maskEmail(staff.getEmail()),
                    e.getClass().getSimpleName(),
                    e.getCause() != null ? e.getCause().toString() : e.getMessage());
        }
        if (!sent) {
            staff.setStatus(StaffAccount.STATUS_EMAIL_FAILED);
        }
        staffAccountRepository.save(staff);

        StaffAccount auditActor = actor != null ? actor : staff;
        audit(auditActor, auditAction, staff, reason,
                "{\"email_sent\":" + sent + ",\"invite_expires_at\":\"" + staff.getInviteExpiresAt() + "\"}");
        if (!sent) {
            audit(auditActor, "staff_invite_email_failed", staff, null, null);
        }
    }

    String inviteText(StaffAccount staff, String oneTimePassword) {
        String url = staffProperties.getLoginUrl();
        return "Добрый день! Для вас готов доступ в админ-панель Nadoo.\n"
                + "\n"
                + "Логин: " + staff.getEmail() + "\n"
                + "Пароль: " + oneTimePassword + "\n"
                + "Роль: " + StaffRoles.label(staff.getRole()) + "\n"
                + "Адрес входа: " + url + "\n"
                + "\n"
                + "Этот пароль одноразовый. При первом входе его нужно заменить на свой.\n"
                + "Если вы не ждали это письмо, просто не используйте его.\n"
                + "\n"
                + "Войти в админ-панель: " + url + "\n"
                + "\n"
                + "Важно! Новый пароль должен соответствовать следующим требованиям:\n"
                + "— есть цифры;\n"
                + "— от 12 до 20 знаков;\n"
                + "— есть заглавные и строчные буквы;\n"
                + "— есть спецсимволы;\n"
                + "— пароль нужно менять не реже одного раза в 3 месяца.\n";
    }

    String inviteHtml(StaffAccount staff, String oneTimePassword) {
        String url = staffProperties.getLoginUrl();
        String email = escapeHtml(staff.getEmail());
        String password = escapeHtml(oneTimePassword);
        String role = escapeHtml(StaffRoles.label(staff.getRole()));
        String safeUrl = escapeHtml(url);
        return """
                <!DOCTYPE html>
                <html lang="ru">
                <body style="margin:0;padding:0;background:#f4f6f5;">
                <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="background:#f4f6f5;">
                  <tr><td align="center" style="padding:32px 16px;">
                    <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="max-width:560px;background:#ffffff;border-radius:16px;">
                      <tr><td align="center" style="padding:28px 28px 8px;">
                        <img src="%s" width="64" height="64" alt="Nadoo" style="display:block;border:0;border-radius:16px;">
                      </td></tr>
                      <tr><td style="padding:8px 28px 0;font-family:Arial,Helvetica,sans-serif;font-size:16px;line-height:1.5;color:#1a2b27;">
                        <p style="margin:0 0 18px;">Добрый день! Для вас готов доступ в админ-панель Nadoo.</p>
                        <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="background:#eef1f0;border-radius:12px;">
                          <tr><td style="padding:18px 20px;font-family:Arial,Helvetica,sans-serif;font-size:15px;line-height:1.7;color:#1a2b27;">
                            <div><strong>Логин:</strong> <a href="mailto:%s" style="color:#0b6bcb;text-decoration:none;">%s</a></div>
                            <div><strong>Пароль:</strong> %s</div>
                            <div><strong>Роль:</strong> %s</div>
                            <div><strong>Адрес входа:</strong> <a href="%s" style="color:#0b6bcb;text-decoration:none;">%s</a></div>
                            <p style="margin:14px 0 0;font-size:13px;color:#5a6b66;">Пароль одноразовый. При первом входе его нужно заменить на свой.</p>
                          </td></tr>
                        </table>
                        <table role="presentation" cellpadding="0" cellspacing="0" style="margin:24px auto;">
                          <tr><td align="center" style="border-radius:10px;background:#2f3a37;">
                            <a href="%s" style="display:inline-block;padding:14px 28px;font-family:Arial,Helvetica,sans-serif;font-size:15px;font-weight:700;color:#ffffff;text-decoration:none;border-radius:10px;">
                              Войти в админ-панель
                            </a>
                          </td></tr>
                        </table>
                        <p style="margin:8px 0 6px;font-weight:700;">Важно! Новый пароль должен соответствовать следующим требованиям:</p>
                        <ul style="margin:0;padding-left:20px;color:#3d4f4a;font-size:14px;">
                          <li>есть цифры;</li>
                          <li>от 12 до 20 знаков;</li>
                          <li>есть заглавные и строчные буквы;</li>
                          <li>есть спецсимволы;</li>
                          <li>пароль нужно менять не реже одного раза в 3 месяца.</li>
                        </ul>
                        <p style="margin:20px 0 0;font-size:13px;color:#7a8a85;">Если вы не ждали это письмо, просто не используйте его.</p>
                      </td></tr>
                      <tr><td style="padding:20px 28px 28px;font-family:Arial,Helvetica,sans-serif;font-size:12px;color:#8a9a95;">
                        Nadoo · noreply@nadoo.ru
                      </td></tr>
                    </table>
                  </td></tr>
                </table>
                </body>
                </html>
                """.formatted(LOGO_URL, email, email, password, role, safeUrl, safeUrl, safeUrl);
    }

    private static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    // ---------------------------------------------------------------- access helpers

    private StaffAccount requireActor(UUID actorId, StaffPermissions.Permission permission) {
        StaffAccount actor = actorId != null ? staffAccountRepository.findById(actorId).orElse(null) : null;
        if (actor == null || !actor.isActive() || !StaffPermissions.has(actor.getRole(), permission)) {
            throw new StaffAccessException(HttpStatus.FORBIDDEN, "forbidden", "Нет доступа");
        }
        return actor;
    }

    private StaffAccount requireTarget(UUID staffId) {
        StaffAccount target = staffId != null ? staffAccountRepository.findById(staffId).orElse(null) : null;
        if (target == null) {
            throw new StaffAccessException(HttpStatus.NOT_FOUND, "not_found", "Сотрудник не найден");
        }
        return target;
    }

    private StaffAccount requireManageable(StaffAccount actor, UUID staffId) {
        StaffAccount target = requireTarget(staffId);
        if (actor.getId().equals(target.getId())) {
            throw new StaffAccessException(HttpStatus.FORBIDDEN, "cannot_manage_self",
                    "Нельзя менять собственный доступ. Пароль меняется в профиле.");
        }
        if (StaffRoles.OWNER.equals(target.getRole())) {
            throw new StaffAccessException(HttpStatus.FORBIDDEN, "cannot_manage_owner",
                    "Доступ владельца платформы изменить нельзя");
        }
        if (!StaffPermissions.canManage(actor.getRole(), target.getRole())) {
            throw new StaffAccessException(HttpStatus.FORBIDDEN, "cannot_manage_role",
                    "Вы не можете управлять сотрудником с ролью «" + StaffRoles.label(target.getRole()) + "»");
        }
        return target;
    }

    private Map<String, Object> card(StaffAccount s, StaffAccount actor, Map<UUID, StaffAccount> cache, Instant now) {
        String status = StaffViews.effectiveStatus(s, now);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId().toString());
        m.put("email", s.getEmail());
        m.put("display_name", s.getDisplayName());
        m.put("role", s.getRole());
        m.put("role_label", StaffRoles.label(s.getRole()));
        m.put("status", status);
        m.put("status_label", StaffViews.statusLabel(status));
        m.put("invited_at", StaffViews.iso(s.getInvitedAt()));
        m.put("invite_expires_at", StaffViews.iso(s.getInviteExpiresAt()));
        m.put("last_login_at", StaffViews.iso(s.getLastLoginAt()));
        m.put("disabled_at", StaffViews.iso(s.getDisabledAt()));
        m.put("password_changed_at", StaffViews.iso(s.getPasswordChangedAt()));
        m.put("created_at", StaffViews.iso(s.getCreatedAt()));
        if (s.getInvitedByStaffId() != null) {
            m.put("invited_by_staff_id", s.getInvitedByStaffId().toString());
            StaffAccount inviter = cache != null
                    ? cache.get(s.getInvitedByStaffId())
                    : staffAccountRepository.findById(s.getInvitedByStaffId()).orElse(null);
            m.put("invited_by_name", inviter != null ? inviter.getDisplayName() : null);
        } else {
            m.put("invited_by_staff_id", null);
            m.put("invited_by_name", null);
        }
        boolean manageable = actor != null
                && !actor.getId().equals(s.getId())
                && StaffPermissions.canManage(actor.getRole(), s.getRole());
        boolean pendingInvite = StaffAccount.STATUS_INVITED.equals(status)
                || StaffAccount.STATUS_EMAIL_FAILED.equals(status)
                || StaffAccount.STATUS_INVITE_EXPIRED.equals(status);
        Map<String, Object> actions = new LinkedHashMap<>();
        actions.put("resend_invite", manageable && pendingInvite);
        actions.put("set_role", manageable);
        actions.put("reset_password", manageable && !StaffAccount.STATUS_DISABLED.equals(status));
        actions.put("disable", manageable && !StaffAccount.STATUS_DISABLED.equals(status));
        actions.put("enable", manageable && StaffAccount.STATUS_DISABLED.equals(status));
        m.put("actions", actions);
        m.put("assignable_roles", manageable ? StaffPermissions.assignableRoles(actor.getRole()) : List.of());
        m.put("is_owner", StaffRoles.OWNER.equals(s.getRole()));
        m.put("is_self", actor != null && actor.getId().equals(s.getId()));
        return m;
    }

    private void audit(StaffAccount actor, String action, StaffAccount target, String reason, String extraJson) {
        StringBuilder meta = new StringBuilder("{\"target_staff_id\":\"").append(target.getId())
                .append("\",\"target_email\":\"").append(StaffViews.jsonEsc(target.getEmail()))
                .append("\",\"target_role\":\"").append(target.getRole()).append('"');
        if (extraJson != null && extraJson.length() > 2) {
            meta.append(',').append(extraJson, 1, extraJson.length() - 1);
        }
        meta.append('}');
        adminAuditService.log(actor.getId(), action, null, null, null, reason, meta.toString());
    }

    private void reportCritical(StaffAccount actor, String action, String message) {
        try {
            securityEventService.reportAdminAction(actor.getId(), action, message, null);
        } catch (Exception ignored) {
            /* телеметрия не блокирует действие */
        }
    }
}
