package com.solvehelp.platform.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * По истечении 60 минут бесплатной брони без получения вещи — автоматический старт платной аренды
 * и списание первого периода (как при подтверждении получения арендатором).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RentalBookingExpiryScheduler {

    private final DealsService dealsService;

    @Scheduled(fixedDelayString = "${app.rental.booking-expiry.poll-ms:60000}")
    public void processExpiredBookings() {
        try {
            dealsService.processExpiredRentalBookings(Instant.now());
        } catch (Exception e) {
            log.warn("booking expiry batch failed: {}", e.getMessage());
        }
    }
}
