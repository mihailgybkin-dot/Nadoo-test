package com.solvehelp.platform.service;

import java.util.Optional;

/** ФИО и паспорт, которые специалист переписывает со скана при одобрении. */
public final class PassportRequisites {

    public record Parsed(String lastName, String firstName, String middleName, String series, String number) {}

    private PassportRequisites() {}

    public static Optional<String> validate(String lastName, String firstName, String middleName,
                                            String series, String number) {
        if (cleanName(lastName).isEmpty() || cleanName(firstName).isEmpty()) {
            return Optional.of("Впишите фамилию и имя как в паспорте");
        }
        if (cleanName(lastName).length() > 100 || cleanName(firstName).length() > 100
                || cleanName(middleName).length() > 100) {
            return Optional.of("Слишком длинное имя");
        }
        String seriesDigits = digits(series);
        String numberDigits = digits(number);
        if (seriesDigits.length() != 4 || numberDigits.length() != 6) {
            return Optional.of("Серия паспорта — 4 цифры, номер — 6 цифр");
        }
        return Optional.empty();
    }

    public static Parsed parse(String lastName, String firstName, String middleName,
                               String series, String number) {
        return new Parsed(
                cleanName(lastName),
                cleanName(firstName),
                cleanName(middleName),
                digits(series),
                digits(number));
    }

    static String cleanName(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().replaceAll("\\s+", " ");
    }

    static String digits(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("\\D", "");
    }
}
