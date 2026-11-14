package com.solvehelp.platform.util;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Парсинг строк вида «Ключ: значение» из описания объявления аренды (как на фронте в RentalDetail).
 */
public final class RentalDescriptionMeta {

    private RentalDescriptionMeta() {}

    private static String line(String description, String key) {
        if (description == null) return null;
        Matcher m = Pattern.compile("(^|\\n)" + Pattern.quote(key) + ": ([^\\n]+)", Pattern.MULTILINE).matcher(description);
        return m.find() ? m.group(2).trim() : null;
    }

    private static int digits(String s) {
        if (s == null) return 0;
        String d = s.replaceAll("\\D", "");
        if (d.isEmpty()) return 0;
        try {
            return Integer.parseInt(d);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static String deliveryMode(String description) {
        BigDecimal city = cityDeliveryFeeRub(description);
        boolean hasCityLine = hasCityDeliveryLine(description);
        boolean compactOut = line(description, "ДоставкаЗаГород") != null
                && "да".equalsIgnoreCase(line(description, "ДоставкаЗаГород").trim());
        String v = line(description, "Способ получения");
        if (v == null || v.isBlank()) {
            if (compactOut || city.compareTo(BigDecimal.ZERO) > 0 || hasCityLine) {
                return "both";
            }
            return "pickup";
        }
        String x = v.toLowerCase();
        String base;
        if (x.contains("доставка") && x.contains("самовывоз")) {
            base = "both";
        } else if (x.contains("доставк")) {
            base = "delivery";
        } else {
            base = "pickup";
        }
        if ("pickup".equals(base) && (city.compareTo(BigDecimal.ZERO) > 0 || hasCityLine)) {
            return "both";
        }
        return base;
    }

    public static boolean hasDepositLine(String description) {
        return line(description, "Залог") != null;
    }

    public static BigDecimal depositRub(String description) {
        String v = line(description, "Залог");
        int n = digits(v);
        return BigDecimal.valueOf(n);
    }

    /** Вставляет или обновляет строку «Залог: …» в служебном блоке описания (до текста объявления). */
    public static String upsertDepositLine(String description, BigDecimal depositAmount) {
        BigDecimal d = depositAmount != null ? depositAmount.max(BigDecimal.ZERO) : BigDecimal.ZERO;
        String depositLine = "Залог: " + d.stripTrailingZeros().toPlainString() + " ₽";
        String desc = description != null ? description.trim() : "";
        String without = desc.replaceAll("(?m)^Залог\\s*[:：]\\s*[^\\n]*\\r?\\n?", "").trim();
        if (without.isEmpty()) {
            return depositLine;
        }
        int para = without.indexOf("\n\n");
        if (para < 0) {
            return without + "\n" + depositLine;
        }
        String head = without.substring(0, para).trim();
        String tail = without.substring(para + 2).trim();
        return tail.isEmpty() ? head + "\n" + depositLine : head + "\n" + depositLine + "\n\n" + tail;
    }

    public static BigDecimal hourlyRateRub(String description) {
        String v = line(description, "ЦенаЧас");
        if (v != null && !v.isBlank()) {
            int n = digits(v);
            if (n > 0) {
                return BigDecimal.valueOf(n);
            }
        }
        v = line(description, "Почасовая");
        return BigDecimal.valueOf(digits(v));
    }

    public static BigDecimal cityDeliveryFeeRub(String description) {
        String v = line(description, "ДоставкаГородЦена");
        if (v != null && !v.isBlank()) {
            return BigDecimal.valueOf(digits(v));
        }
        v = line(description, "Доставка в пределах города");
        return BigDecimal.valueOf(digits(v));
    }

    /** Строка с тарифом доставки по городу есть в описании (в т.ч. «бесплатно» / 0 ₽). */
    public static boolean hasCityDeliveryLine(String description) {
        if (line(description, "Доставка в пределах города") != null) {
            return true;
        }
        String dg = line(description, "ДоставкаГород");
        return dg != null && "да".equalsIgnoreCase(dg.trim());
    }

    public static boolean outOfCityNegotiated(String description) {
        String v = line(description, "За город по согласованию");
        if (v != null && "да".equalsIgnoreCase(v.trim())) {
            return true;
        }
        String z = line(description, "ДоставкаЗаГород");
        return z != null && "да".equalsIgnoreCase(z.trim());
    }

    public static BigDecimal buyoutPriceRub(String description) {
        String v = line(description, "ЦенаВыкупа");
        if (v != null && !v.isBlank()) {
            int n = digits(v);
            if (n > 0) {
                return BigDecimal.valueOf(n);
            }
        }
        v = line(description, "Аренда с выкупом");
        return BigDecimal.valueOf(digits(v));
    }

    /** Галочка: возможна оплата залога наличными вне платформы. */
    public static boolean cashDepositAllowed(String description) {
        String v = line(description, "ЗалогНаличка");
        return v != null && "да".equalsIgnoreCase(v.trim());
    }

    /** Галочка: на встрече могут потребоваться доп. документы. */
    public static boolean meetupExtraDocs(String description) {
        String v = line(description, "ДокументыВстреча");
        return v != null && "да".equalsIgnoreCase(v.trim());
    }

    public static String meetupExtraDocsNote(String description) {
        String v = line(description, "ДокументыВстречаТекст");
        return v != null ? v.trim() : "";
    }
}
