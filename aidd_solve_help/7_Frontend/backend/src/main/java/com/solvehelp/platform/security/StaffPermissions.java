package com.solvehelp.platform.security;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.solvehelp.platform.security.StaffRoles.*;

/**
 * Единая матрица прав админ-панели: какие разделы и действия доступны роли, кто кем управляет.
 * Сервер проверяет её на каждом запросе; фронт получает тот же список через /staff/auth/me.
 */
public final class StaffPermissions {

    public enum Permission {
        DASHBOARD_VIEW,
        /** Оборот, комиссия, выплаты в обзоре. */
        DASHBOARD_FINANCE,
        /** Очереди модерации/верификации в обзоре. */
        DASHBOARD_QUEUES,
        LISTINGS_VIEW,
        LISTINGS_MODERATE,
        /** Служебные операции над объявлениями (пересчёт координат и т.п.). */
        LISTINGS_MAINTENANCE,
        VERIFICATION_VIEW,
        VERIFICATION_DECIDE,
        USERS_VIEW,
        /** Полная карточка: баланс, VK id, история верификации. */
        USERS_VIEW_FULL,
        USERS_SUSPEND,
        USERS_DOSSIER,
        DEALS_VIEW,
        /** Отмена, принудительные выплаты, завершение, решение спора вне обращения. */
        DEALS_MANAGE,
        INBOX_VIEW,
        INBOX_ACT,
        /** Блокировка пользователя и ручная смена/сверка статуса денег из обращения. */
        INBOX_ACT_PRIVILEGED,
        ERRORS_VIEW,
        SECURITY_VIEW,
        PAYOUTS_VIEW,
        PAYOUTS_MANAGE,
        AUDIT_VIEW,
        STAFF_VIEW,
        STAFF_MANAGE
    }

    /** Разделы меню → право, открывающее раздел. Порядок = порядок меню. */
    public static final Map<String, Permission> SECTIONS;

    static {
        Map<String, Permission> s = new LinkedHashMap<>();
        s.put("dashboard", Permission.DASHBOARD_VIEW);
        s.put("listings", Permission.LISTINGS_VIEW);
        s.put("verification", Permission.VERIFICATION_VIEW);
        s.put("users", Permission.USERS_VIEW);
        s.put("deals", Permission.DEALS_VIEW);
        s.put("inbox", Permission.INBOX_VIEW);
        s.put("errors", Permission.ERRORS_VIEW);
        s.put("security", Permission.SECURITY_VIEW);
        s.put("payouts", Permission.PAYOUTS_VIEW);
        s.put("audit", Permission.AUDIT_VIEW);
        s.put("staff", Permission.STAFF_VIEW);
        SECTIONS = Collections.unmodifiableMap(s);
    }

    /** Действия обращения, недоступные поддержке (обход обычного решения / блокировка). */
    public static final Set<String> PRIVILEGED_INBOX_ACTIONS = Set.of(
            "suspend_user",
            "set_money_status",
            "reconcile_money_status"
    );

    private static final Map<String, Set<Permission>> MATRIX;

    static {
        Set<Permission> fullOps = EnumSet.allOf(Permission.class);
        fullOps.remove(Permission.STAFF_VIEW);
        fullOps.remove(Permission.STAFF_MANAGE);

        Set<Permission> owner = EnumSet.allOf(Permission.class);
        Set<Permission> techCofounder = EnumSet.allOf(Permission.class);

        Set<Permission> moderator = EnumSet.of(
                Permission.DASHBOARD_VIEW,
                Permission.DASHBOARD_QUEUES,
                Permission.LISTINGS_VIEW,
                Permission.LISTINGS_MODERATE,
                Permission.VERIFICATION_VIEW,
                Permission.VERIFICATION_DECIDE,
                Permission.USERS_VIEW,
                Permission.USERS_VIEW_FULL,
                Permission.DEALS_VIEW);

        Set<Permission> support = EnumSet.of(
                Permission.DASHBOARD_VIEW,
                Permission.INBOX_VIEW,
                Permission.INBOX_ACT,
                Permission.DEALS_VIEW,
                Permission.USERS_VIEW);

        Set<Permission> ceo = EnumSet.of(
                Permission.DASHBOARD_VIEW,
                Permission.DASHBOARD_FINANCE);

        Map<String, Set<Permission>> m = new LinkedHashMap<>();
        m.put(OWNER, Collections.unmodifiableSet(owner));
        m.put(TECH_COFOUNDER, Collections.unmodifiableSet(techCofounder));
        m.put(ADMIN, Collections.unmodifiableSet(fullOps));
        m.put(MODERATOR, Collections.unmodifiableSet(moderator));
        m.put(SUPPORT, Collections.unmodifiableSet(support));
        m.put(CEO, Collections.unmodifiableSet(ceo));
        MATRIX = Collections.unmodifiableMap(m);
    }

    private StaffPermissions() {
    }

    public static Set<Permission> permissionsOf(String role) {
        if (role == null) {
            return Set.of();
        }
        return MATRIX.getOrDefault(role, Set.of());
    }

    public static boolean has(String role, Permission permission) {
        return permission != null && permissionsOf(role).contains(permission);
    }

    public static List<String> sectionsOf(String role) {
        Set<Permission> perms = permissionsOf(role);
        return SECTIONS.entrySet().stream()
                .filter(e -> perms.contains(e.getValue()))
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * Роли, которые актор может выдать через раздел «Сотрудники».
     * Владельца через форму назначить нельзя никому.
     */
    public static List<String> assignableRoles(String actorRole) {
        if (OWNER.equals(actorRole)) {
            return List.of(TECH_COFOUNDER, ADMIN, MODERATOR, SUPPORT, CEO);
        }
        if (TECH_COFOUNDER.equals(actorRole)) {
            return List.of(MODERATOR, SUPPORT);
        }
        return List.of();
    }

    public static boolean canAssignRole(String actorRole, String newRole) {
        return newRole != null && assignableRoles(actorRole).contains(newRole);
    }

    /**
     * Может ли актор управлять сотрудником с ролью targetRole (переотправка, роль, сброс, отключение).
     * Владельца не может трогать никто.
     */
    public static boolean canManage(String actorRole, String targetRole) {
        if (targetRole == null || OWNER.equals(targetRole)) {
            return false;
        }
        if (OWNER.equals(actorRole)) {
            return true;
        }
        if (TECH_COFOUNDER.equals(actorRole)) {
            return MODERATOR.equals(targetRole) || SUPPORT.equals(targetRole);
        }
        return false;
    }

    public static boolean canRunInboxAction(String role, String action) {
        if (!has(role, Permission.INBOX_ACT)) {
            return false;
        }
        String act = action != null ? action.trim().toLowerCase() : "";
        if (PRIVILEGED_INBOX_ACTIONS.contains(act)) {
            return has(role, Permission.INBOX_ACT_PRIVILEGED);
        }
        return true;
    }
}
