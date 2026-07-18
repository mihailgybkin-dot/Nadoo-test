package com.solvehelp.platform.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Регламентная обработка сделок: таймауты осмотра, автоназначение исполнителя, санкции за просрочки
 * и автоотмена просроченных броней (бесплатное окно + льготное время истекло, передача не началась —
 * полный возврат заморозки арендатору). Автосписания платной аренды по таймеру брони нет:
 * списание — только после фактической передачи вещи.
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
