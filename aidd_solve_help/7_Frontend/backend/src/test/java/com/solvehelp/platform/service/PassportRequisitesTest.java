package com.solvehelp.platform.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PassportRequisitesTest {

    @Test
    void acceptsNameAndPassportDigits() {
        assertTrue(PassportRequisites.validate("Иванов", "Иван", "", "4510", "123456").isEmpty());
        assertTrue(PassportRequisites.validate("Иванов", "Иван", "Иванович", "45 10", "123-456").isEmpty());
        var parsed = PassportRequisites.parse(" Иванов ", "Иван", "  ", "45 10", "123 456");
        assertEquals("Иванов", parsed.lastName());
        assertEquals("Иван", parsed.firstName());
        assertEquals("", parsed.middleName());
        assertEquals("4510", parsed.series());
        assertEquals("123456", parsed.number());
    }

    @Test
    void rejectsMissingNameOrShortPassport() {
        assertTrue(PassportRequisites.validate("", "Иван", "", "4510", "123456").isPresent());
        assertTrue(PassportRequisites.validate("Иванов", "", "", "4510", "123456").isPresent());
        assertTrue(PassportRequisites.validate("Иванов", "Иван", "", "451", "123456").isPresent());
        assertTrue(PassportRequisites.validate("Иванов", "Иван", "", "4510", "12345").isPresent());
    }
}
