package com.solvehelp.platform.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RentalCardPaymentServiceDurationTest {

    @Test
    void dailyTwoDaysChargesTwoPeriods() {
        BigDecimal day = new BigDecimal("500.00");
        assertEquals(new BigDecimal("1000.00"),
                RentalCardPaymentService.rentForDuration(day, "daily", 2));
        assertEquals(new BigDecimal("500.00"),
                RentalCardPaymentService.rentForDuration(day, "daily", 1));
        assertEquals(new BigDecimal("500.00"),
                RentalCardPaymentService.rentForDuration(day, "hourly", 1));
        assertEquals(new BigDecimal("1500.00"),
                RentalCardPaymentService.rentForDuration(day, "hourly", 3));
        assertTrue(RentalCardPaymentService.isShortDuration("hourly", 5));
        assertTrue(RentalCardPaymentService.isShortDuration("hourly", 24));
    }
}
