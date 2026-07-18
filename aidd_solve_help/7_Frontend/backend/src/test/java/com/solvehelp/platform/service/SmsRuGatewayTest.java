package com.solvehelp.platform.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SmsRuGatewayTest {

    @Test
    void normalizePhone_russianFormats() {
        assertEquals("79001234567", SmsRuGateway.normalizePhone("+79001234567"));
        assertEquals("79001234567", SmsRuGateway.normalizePhone("89001234567"));
        assertEquals("79001234567", SmsRuGateway.normalizePhone("9001234567"));
    }

    @Test
    void normalizePhone_rejectsInvalid() {
        assertThrows(IllegalArgumentException.class, () -> SmsRuGateway.normalizePhone("123"));
    }
}
