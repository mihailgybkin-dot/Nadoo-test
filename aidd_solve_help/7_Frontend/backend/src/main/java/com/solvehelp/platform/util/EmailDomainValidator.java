package com.solvehelp.platform.util;

import java.util.Locale;
import java.util.Set;

/**
 * Ограничение доменов email для регистрации (требования РФ: без Gmail и Apple iCloud).
 */
public final class EmailDomainValidator {

    public static final String FORBIDDEN_DOMAIN_MESSAGE =
            "Регистрация с почтой Gmail и Apple (iCloud) недоступна. "
                    + "Используйте российский почтовый сервис (например, Mail.ru, Yandex, Rambler).";

    private static final Set<String> FORBIDDEN_DOMAINS = Set.of(
            "gmail.com",
            "googlemail.com",
            "icloud.com",
            "me.com",
            "mac.com"
    );

    private EmailDomainValidator() {
    }

    public static String normalize(String email) {
        if (email == null) {
            return null;
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean isValidFormat(String email) {
        String normalized = normalize(email);
        return normalized != null && normalized.matches(".+@.+\\..+");
    }

    public static boolean isForbiddenDomain(String email) {
        String domain = extractDomain(email);
        return domain != null && FORBIDDEN_DOMAINS.contains(domain);
    }

    public static void validateAllowed(String email) {
        String normalized = normalize(email);
        if (!isValidFormat(normalized)) {
            throw new IllegalArgumentException("Некорректный email");
        }
        if (isForbiddenDomain(normalized)) {
            throw new IllegalArgumentException(FORBIDDEN_DOMAIN_MESSAGE);
        }
    }

    public static String extractDomain(String email) {
        String normalized = normalize(email);
        if (normalized == null) {
            return null;
        }
        int at = normalized.lastIndexOf('@');
        if (at < 0 || at == normalized.length() - 1) {
            return null;
        }
        return normalized.substring(at + 1);
    }
}
