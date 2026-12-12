package com.solvehelp.platform.payment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Справочник банков СБП для кошелька и выплат (id НСПК / тестовый id Paygine).
 */
public final class SbpBanks {

    public static final String TEST_BANK_ID = "1crt88888881";
    public static final String TEST_BANK_NAME = "Тестовый банк Paygine";

    private static final List<Bank> BANKS = List.of(
            new Bank(TEST_BANK_ID, TEST_BANK_NAME, "test", "#5B8DEF"),
            new Bank("100000000111", "Сбербанк", "sber", "#21A038"),
            new Bank("100000000004", "Т-Банк", "tbank", "#FFDD2D"),
            new Bank("100000000008", "Альфа-Банк", "alfa", "#EF3124"),
            new Bank("100000000005", "ВТБ", "vtb", "#0A2973"),
            new Bank("100000000001", "Газпромбанк", "gpb", "#0079C2"),
            new Bank("100000000007", "Райффайзенбанк", "raif", "#FFE600"),
            new Bank("100000000015", "Открытие", "open", "#00B4E6"),
            new Bank("100000000013", "Совкомбанк", "sovcom", "#B51F35"),
            new Bank("100000000016", "Почта Банк", "pochta", "#4B2D83"),
            new Bank("100000000017", "МТС Банк", "mts", "#E30611"),
            new Bank("100000000273", "Озон Банк", "ozon", "#005BFF"),
            new Bank("100000000150", "Яндекс Банк", "yandex", "#FC3F1D"),
            new Bank("100000000020", "Россельхозбанк", "rshb", "#007A33"),
            new Bank("100000000010", "Промсвязьбанк", "psb", "#FF6600")
    );

    private SbpBanks() {
    }

    public record Bank(String id, String name, String slug, String color) {}

    public static List<Bank> all() {
        return BANKS;
    }

    public static String nameOf(String bankId) {
        if (bankId == null || bankId.isBlank()) {
            return "СБП";
        }
        String id = bankId.trim();
        return BANKS.stream()
                .filter(b -> b.id().equalsIgnoreCase(id))
                .map(Bank::name)
                .findFirst()
                .orElse("СБП");
    }

    public static String slugOf(String bankId) {
        if (bankId == null || bankId.isBlank()) {
            return "sbp";
        }
        return BANKS.stream()
                .filter(b -> b.id().equalsIgnoreCase(bankId.trim()))
                .map(Bank::slug)
                .findFirst()
                .orElse("sbp");
    }

    public static String colorOf(String bankId) {
        if (bankId == null || bankId.isBlank()) {
            return "#5B8DEF";
        }
        return BANKS.stream()
                .filter(b -> b.id().equalsIgnoreCase(bankId.trim()))
                .map(Bank::color)
                .findFirst()
                .orElse("#5B8DEF");
    }

    public static List<Map<String, Object>> toMaps(String extraTestBankId) {
        return toMaps(extraTestBankId, true);
    }

    public static List<Map<String, Object>> toMaps(String extraTestBankId, boolean includeTestBank) {
        LinkedHashMap<String, Bank> uniq = new LinkedHashMap<>();
        for (Bank b : BANKS) {
            if (!includeTestBank && TEST_BANK_ID.equalsIgnoreCase(b.id())) {
                continue;
            }
            uniq.put(b.id().toLowerCase(), b);
        }
        if (includeTestBank && extraTestBankId != null && !extraTestBankId.isBlank()
                && !uniq.containsKey(extraTestBankId.trim().toLowerCase())) {
            Bank extra = new Bank(extraTestBankId.trim(), TEST_BANK_NAME, "test", "#5B8DEF");
            uniq.put(extra.id().toLowerCase(), extra);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Bank b : uniq.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.id());
            m.put("name", b.name());
            m.put("slug", b.slug());
            m.put("color", b.color());
            out.add(m);
        }
        return out;
    }
}
