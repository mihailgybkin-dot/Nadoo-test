package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.repository.AppNotificationRepository;
import com.solvehelp.platform.repository.DealRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Одноразовый откат тестовой брони Best2Pay, застрявшей без активной аренды.
 * Идемпотентно: повторный старт не трогает уже отменённую сделку.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaygineTestDealRollback {

    private static final UUID TEST_DEAL_ID = UUID.fromString("14040ed4-92fd-49dd-81de-69ab221b3684");

    private final DealRepository dealRepository;
    private final EscrowPaymentService escrowPaymentService;
    private final AppNotificationRepository appNotificationRepository;

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void rollbackStuckTestRental() {
        Deal d = dealRepository.findById(TEST_DEAL_ID).orElse(null);
        if (d == null || !"rental".equals(d.getDealType())) {
            return;
        }
        if ("cancelled".equals(d.getStatus()) || "completed".equals(d.getStatus())) {
            return;
        }
        d.setStatus("cancelled");
        d.setCompletedAt(Instant.now());
        d.setBookingFreeUntilAt(null);
        d.setRentalNextChargeAt(null);
        dealRepository.save(d);
        escrowPaymentService.abandonOpenEscrow(TEST_DEAL_ID, "Откат тестовой брони");
        appNotificationRepository.deleteByPayloadContainingDealId(TEST_DEAL_ID.toString());
        log.warn("Rolled back test rental {}", TEST_DEAL_ID);
    }
}
