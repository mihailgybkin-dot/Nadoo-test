package com.solvehelp.platform.security;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Роли сотрудников админ-панели и их подписи для UI/писем. */
public final class StaffRoles {

    public static final String OWNER = "OWNER";
    public static final String TECH_COFOUNDER = "TECH_COFOUNDER";
    public static final String ADMIN = "ADMIN";
    public static final String MODERATOR = "MODERATOR";
    public static final String SUPPORT = "SUPPORT";
    public static final String CEO = "CEO";

    /** Порядок = старшинство (для сортировки и UI). */
    public static final List<String> ALL = List.of(OWNER, TECH_COFOUNDER, ADMIN, MODERATOR, SUPPORT, CEO);

    /** Полный операционный доступ к разделам площадки. */
    public static final Set<String> FULL_ADMIN = Set.of(OWNER, TECH_COFOUNDER, ADMIN);

    /** Authority, которую получает любой запрос со staff-токеном (отличает от пользовательского JWT). */
    public static final String AUTHORITY_STAFF = "STAFF";

    /** Staff-токен валиден, но нужно задать/сменить пароль — разделы админки закрыты. */
    public static final String AUTHORITY_PASSWORD_CHANGE_REQUIRED = "STAFF_PASSWORD_CHANGE_REQUIRED";

    private static final Map<String, String> LABELS = Map.of(
            OWNER, "Владелец платформы",
            TECH_COFOUNDER, "Технический сооснователь",
            ADMIN, "Администратор",
            MODERATOR, "Модератор",
            SUPPORT, "Поддержка",
            CEO, "CEO"
    );

    private StaffRoles() {
    }

    public static boolean isValid(String role) {
        return role != null && LABELS.containsKey(role);
    }

    /** @return роль в верхнем регистре или null, если такой роли нет */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String r = raw.trim().toUpperCase(Locale.ROOT);
        return isValid(r) ? r : null;
    }

    public static String label(String role) {
        return role != null ? LABELS.getOrDefault(role, role) : "";
    }

    public static String authority(String role) {
        return "ROLE_" + role;
    }
}
