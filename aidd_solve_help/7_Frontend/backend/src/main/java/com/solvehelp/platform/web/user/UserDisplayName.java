package com.solvehelp.platform.web.user;

import com.solvehelp.platform.domain.User;

/** Публичное имя для карточек объявлений (как в /users/{id}/profile). */
public final class UserDisplayName {

    private UserDisplayName() {
    }

    public static String from(User u) {
        if (u == null) {
            return "Пользователь";
        }
        String nick = u.getNickname() != null ? u.getNickname().trim() : "";
        if (!nick.isEmpty()) {
            return nick;
        }
        String fn = u.getFirstName() != null ? u.getFirstName().trim() : "";
        String ln = u.getLastName() != null ? u.getLastName().trim() : "";
        String display = (fn + " " + ln).trim();
        if (display.isEmpty() && u.getPhone() != null && !u.getPhone().isBlank()) {
            display = u.getPhone();
        }
        if (display.isEmpty()) {
            display = "Пользователь";
        }
        return display;
    }

    /** ФИО как в паспорте (для акта и контрагента после активации аренды). */
    public static String legalFio(User u) {
        if (u == null) {
            return "";
        }
        String ln = u.getLastName() != null ? u.getLastName().trim() : "";
        String fn = u.getFirstName() != null ? u.getFirstName().trim() : "";
        String mn = u.getMiddleName() != null ? u.getMiddleName().trim() : "";
        return (ln + " " + fn + " " + mn).trim().replaceAll("\\s+", " ");
    }
}
