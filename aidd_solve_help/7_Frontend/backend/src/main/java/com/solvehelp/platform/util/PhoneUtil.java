package com.solvehelp.platform.util;

import java.util.Optional;

/**
 * Нормализация телефона для поиска пользователя (совместимо с форматом регистрации +7…).
 */
public final class PhoneUtil {

    private PhoneUtil() {
    }

    /**
     * Убирает пробелы/скобки, приводит российский 8/9 к +7…
     */
    public static Optional<String> normalizeForLookup(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String s = raw.trim().replaceAll("[\\s\\-\\u00A0()]", "");
        if (s.isEmpty()) {
            return Optional.empty();
        }
        String digits = s.startsWith("+") ? s.substring(1) : s;
        if (!digits.chars().allMatch(Character::isDigit)) {
            return Optional.empty();
        }
        if (digits.startsWith("8") && digits.length() == 11) {
            digits = "7" + digits.substring(1);
        } else if (digits.length() == 10 && digits.startsWith("9")) {
            digits = "7" + digits;
        }
        if (digits.length() < 10 || digits.length() > 15) {
            return Optional.empty();
        }
        return Optional.of("+" + digits);
    }

    public static boolean matchesAuthPattern(String normalized) {
        return normalized != null && normalized.matches("\\+?[0-9]{10,15}");
    }
}
