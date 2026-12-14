package com.solvehelp.platform.service.staff;

import com.solvehelp.platform.domain.StaffAccount;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;

/** Подписи статусов и вспомогательные функции представления сотрудника. */
public final class StaffViews {

    private static final Map<String, String> STATUS_LABELS = Map.of(
            StaffAccount.STATUS_INVITED, "Приглашён",
            StaffAccount.STATUS_EMAIL_FAILED, "Письмо не отправлено",
            StaffAccount.STATUS_INVITE_EXPIRED, "Приглашение истекло",
            StaffAccount.STATUS_ACTIVE, "Активен",
            StaffAccount.STATUS_DISABLED, "Отключён"
    );

    private StaffViews() {
    }

    /** Статус с учётом истечения одноразового пароля (в БД обновляется лениво). */
    public static String effectiveStatus(StaffAccount s, Instant now) {
        String st = s.getStatus();
        if ((StaffAccount.STATUS_INVITED.equals(st) || StaffAccount.STATUS_EMAIL_FAILED.equals(st))
                && s.getInviteExpiresAt() != null && !s.getInviteExpiresAt().isAfter(now)) {
            return StaffAccount.STATUS_INVITE_EXPIRED;
        }
        return st;
    }

    public static String statusLabel(String status) {
        return status != null ? STATUS_LABELS.getOrDefault(status, status) : "";
    }

    public static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    public static String maskEmail(String email) {
        if (email == null) {
            return "***";
        }
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }

    public static String iso(Instant t) {
        return t != null ? t.toString() : null;
    }

    static String jsonEsc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
