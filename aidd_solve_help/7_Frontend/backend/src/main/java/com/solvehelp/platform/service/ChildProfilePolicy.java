package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.User;

import java.time.LocalDate;
import java.time.Period;

/**
 * Возрастные правила (единая модель, синхронизирована с юридическими документами):
 * до 14 лет — только детский кабинет; 14–18 — отдельные функции с согласия законного
 * представителя; 18+ — самостоятельное использование. До 18 — персонаж и Надо маркет.
 */
public final class ChildProfilePolicy {

    public static final int CHILD_EXCLUSIVE_MAX_AGE = 14;
    public static final int MINOR_MAX_AGE = 18;

    private static final java.util.Set<String> ALLOWED_MASCOTS = java.util.Set.of(
            "fox", "bear", "eagle"
    );

    private static final java.util.Set<String> ALLOWED_COINS = java.util.Set.of(
            "nadlik", "nadocoin", "nador"
    );

    /** Младше 18 — не может быть исполнителем публичных offline-заданий. */
    public static boolean isPublicTaskExecutorEligible(User u) {
        if (u == null) {
            return false;
        }
        if (isChildAccount(u)) {
            return false;
        }
        int age = ageYears(u);
        return age >= MINOR_MAX_AGE;
    }

    private ChildProfilePolicy() {
    }

    public static int ageYears(User u) {
        if (u == null || u.getDateOfBirth() == null) {
            return -1;
        }
        return Period.between(u.getDateOfBirth(), LocalDate.now()).getYears();
    }

    /** Младше 14 — без карты заданий/аренды, только детский кабинет. */
    public static boolean isChildAccount(User u) {
        int age = ageYears(u);
        return age >= 0 && age < CHILD_EXCLUSIVE_MAX_AGE;
    }

    public static boolean isMinor(User u) {
        int age = ageYears(u);
        return age >= 0 && age < MINOR_MAX_AGE;
    }

    /** Детский профиль: по возрасту или по наличию детского ID (если дата рождения ещё не задана). */
    public static boolean canUseChildProfileFeatures(User u) {
        if (u == null) {
            return false;
        }
        if (isMinor(u) || isChildAccount(u)) {
            return true;
        }
        return u.getChildPublicId() != null && !u.getChildPublicId().isBlank();
    }

    public static boolean isAllowedMascot(String mascot) {
        return mascot != null && ALLOWED_MASCOTS.contains(mascot.trim().toLowerCase());
    }

    public static boolean isAllowedCoin(String coin) {
        return coin != null && ALLOWED_COINS.contains(coin.trim().toLowerCase());
    }

    public static boolean childOnboardingComplete(User u) {
        if (u == null || !canUseChildProfileFeatures(u)) {
            return true;
        }
        if (!isChildAccount(u)) {
            return true;
        }
        return u.getParentId() != null
                && u.getChildMascot() != null && !u.getChildMascot().isBlank()
                && u.getPreferredCoin() != null && !u.getPreferredCoin().isBlank();
    }

    public static boolean isFemaleMascot(String mascot) {
        return "fox".equals(mascot);
    }

    public static boolean isMaleMascot(String mascot) {
        return "bear".equals(mascot) || "eagle".equals(mascot);
    }

    public static boolean mascotMatchesGender(String mascot, String gender) {
        if (mascot == null || gender == null) {
            return false;
        }
        if ("female".equals(gender)) {
            return isFemaleMascot(mascot);
        }
        if ("male".equals(gender)) {
            return isMaleMascot(mascot);
        }
        return false;
    }
}
