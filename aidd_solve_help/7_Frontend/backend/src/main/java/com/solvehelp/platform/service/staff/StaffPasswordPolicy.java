package com.solvehelp.platform.service.staff;

import com.solvehelp.platform.domain.StaffAccount;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** Требования к паролю сотрудника и генерация одноразового пароля. */
public final class StaffPasswordPolicy {

    public static final int MIN_LENGTH = 12;
    public static final int MAX_LENGTH = 20;

    public static final String REASON_INVITE = "invite";
    public static final String REASON_EXPIRED = "expired";

    private static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghijkmnpqrstuvwxyz";
    private static final String DIGITS = "23456789";
    private static final String SPECIAL = "!@#$%^&*-_=+?";
    private static final String ALL = UPPER + LOWER + DIGITS + SPECIAL;
    private static final int GENERATED_LENGTH = 16;

    private static final SecureRandom RANDOM = new SecureRandom();

    private StaffPasswordPolicy() {
    }

    /** @return текст ошибки для пользователя или null, если пароль подходит */
    public static String validate(String password) {
        if (password == null || password.length() < MIN_LENGTH || password.length() > MAX_LENGTH) {
            return "Пароль должен быть от " + MIN_LENGTH + " до " + MAX_LENGTH + " знаков";
        }
        boolean upper = false;
        boolean lower = false;
        boolean digit = false;
        boolean special = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isWhitespace(c)) {
                return "Пароль не должен содержать пробелы";
            }
            if (Character.isUpperCase(c)) {
                upper = true;
            } else if (Character.isLowerCase(c)) {
                lower = true;
            } else if (Character.isDigit(c)) {
                digit = true;
            } else if (!Character.isLetterOrDigit(c)) {
                special = true;
            }
        }
        if (!upper || !lower) {
            return "Пароль должен содержать заглавные и строчные буквы";
        }
        if (!digit) {
            return "Пароль должен содержать цифры";
        }
        if (!special) {
            return "Пароль должен содержать спецсимволы";
        }
        return null;
    }

    /** Одноразовый пароль, сам удовлетворяющий требованиям. */
    public static String generateInvitePassword() {
        char[] out = new char[GENERATED_LENGTH];
        out[0] = pick(UPPER);
        out[1] = pick(LOWER);
        out[2] = pick(DIGITS);
        out[3] = pick(SPECIAL);
        for (int i = 4; i < out.length; i++) {
            out[i] = pick(ALL);
        }
        for (int i = out.length - 1; i > 0; i--) {
            int j = RANDOM.nextInt(i + 1);
            char t = out[i];
            out[i] = out[j];
            out[j] = t;
        }
        return new String(out);
    }

    /**
     * Причина обязательной смены пароля или null.
     * Одноразовый пароль / сброс → invite; постоянный пароль старше maxAgeDays → expired.
     */
    public static String changeRequiredReason(StaffAccount staff, Instant now, int maxAgeDays) {
        if (staff.isMustChangePassword() || staff.getPasswordHash() == null) {
            return REASON_INVITE;
        }
        Instant changedAt = staff.getPasswordChangedAt();
        if (changedAt == null || changedAt.plus(maxAgeDays, ChronoUnit.DAYS).isBefore(now)) {
            return REASON_EXPIRED;
        }
        return null;
    }

    public static Instant passwordExpiresAt(StaffAccount staff, int maxAgeDays) {
        Instant changedAt = staff.getPasswordChangedAt();
        return changedAt != null ? changedAt.plus(maxAgeDays, ChronoUnit.DAYS) : null;
    }

    private static char pick(String alphabet) {
        return alphabet.charAt(RANDOM.nextInt(alphabet.length()));
    }
}
