package com.solvehelp.platform.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class EmailDomainValidatorTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "user@gmail.com",
            "user@Gmail.COM",
            "x@googlemail.com",
            "a@icloud.com",
            "b@me.com",
            "c@mac.com"
    })
    void forbiddenDomains_rejected(String email) {
        assertTrue(EmailDomainValidator.isForbiddenDomain(email));
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> EmailDomainValidator.validateAllowed(email));
        assertEquals(EmailDomainValidator.FORBIDDEN_DOMAIN_MESSAGE, ex.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "user@yandex.ru",
            "user@mail.ru",
            "user@rambler.ru",
            "name@company.co.ru"
    })
    void allowedDomains_ok(String email) {
        assertFalse(EmailDomainValidator.isForbiddenDomain(email));
        assertDoesNotThrow(() -> EmailDomainValidator.validateAllowed(email));
    }

    @Test
    void normalize_lowercasesAndTrims() {
        assertEquals("user@mail.ru", EmailDomainValidator.normalize("  User@Mail.RU "));
    }

    @Test
    void invalidFormat_rejected() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> EmailDomainValidator.validateAllowed("not-an-email"));
        assertEquals("Некорректный email", ex.getMessage());
    }
}
