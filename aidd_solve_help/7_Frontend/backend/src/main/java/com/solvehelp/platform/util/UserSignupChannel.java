package com.solvehelp.platform.util;

import com.solvehelp.platform.domain.User;

/**
 * Канал первоначальной регистрации. Исторически отдельного поля нет — выводим по следам
 * учётки: пароль есть только у email-регистрации, VK ID — у VK ID One Tap, иначе SMS.
 */
public final class UserSignupChannel {

    public static final String VK = "vk";
    public static final String EMAIL = "email";
    public static final String PHONE = "phone";
    public static final String UNKNOWN = "unknown";

    private UserSignupChannel() {
    }

    public static String of(User user) {
        if (user == null) {
            return UNKNOWN;
        }
        boolean password = filled(user.getPasswordHash());
        boolean vk = filled(user.getVkUserId());
        boolean phone = filled(user.getPhone());
        boolean email = filled(user.getEmail());
        // Email+пароль задаётся при регистрации по почте. Если позже привязали VK — всё равно email.
        if (password && email) {
            return EMAIL;
        }
        if (vk) {
            return VK;
        }
        if (phone) {
            return PHONE;
        }
        if (email) {
            return EMAIL;
        }
        return UNKNOWN;
    }

    private static boolean filled(String value) {
        return value != null && !value.isBlank();
    }
}
