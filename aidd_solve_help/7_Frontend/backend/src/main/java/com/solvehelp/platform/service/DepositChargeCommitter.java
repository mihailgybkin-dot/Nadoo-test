package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/**
 * Короткие отдельные транзакции для списания залога: order id и «held» коммитятся
 * сразу, даже если внешний HTTP-запрос оборвётся на туннеле/таймауте прокси.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DepositChargeCommitter {

    private final DealRepository dealRepository;
    private final DealEscrowRepository dealEscrowRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void savePendingOrder(UUID dealId, String orderId) {
        if (dealId == null || orderId == null || orderId.isBlank()) {
            return;
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null || deal.getDepositConfirmedAt() != null) {
            return;
        }
        deal.setDepositHoldPaymentId(orderId.trim());
        deal.setDepositMethod("platform");
        dealRepository.saveAndFlush(deal);
        log.info("Deal {} pending deposit order saved {}", dealId, orderId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void commitCharged(UUID dealId, BigDecimal deposit, BigDecimal depositCharge,
                              BigDecimal periodPart, boolean simulatedHold, String paidOrderId) {
        if (dealId == null) {
            return;
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null) {
            return;
        }
        if (deal.getDepositConfirmedAt() != null) {
            String st = deal.getDepositHoldStatus() != null ? deal.getDepositHoldStatus().trim().toLowerCase() : "";
            if ("held".equals(st) || "captured".equals(st)) {
                return;
            }
        }
        BigDecimal dep = deposit != null ? deposit : nz(deal.getEscrowDepositRub());
        BigDecimal charge = depositCharge != null ? depositCharge : dep;
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow != null) {
            if (simulatedHold) {
                escrow.setAmountRub(nz(escrow.getAmountRub()).add(charge));
                escrow.setStatus("held");
                if (escrow.getHeldAt() == null) {
                    escrow.setHeldAt(Instant.now());
                }
            } else {
                escrow.setAmountRub(nz(escrow.getAmountRub()).add(charge));
                if (!"held".equals(escrow.getStatus())) {
                    escrow.setStatus("held");
                }
            }
            escrow.setDepositRub(dep);
            String cur = escrow.getExternalPaymentId();
            boolean curBad = cur == null || cur.isBlank()
                    || cur.regionMatches(true, 0, "sim", 0, 3);
            if (paidOrderId != null && paidOrderId.matches("\\d{5,}") && curBad) {
                escrow.setExternalPaymentId(paidOrderId);
            }
            dealEscrowRepository.saveAndFlush(escrow);
        }
        if (paidOrderId != null && !paidOrderId.isBlank()) {
            deal.setDepositHoldPaymentId(paidOrderId.trim());
        }
        deal.setDepositHoldStatus("held");
        deal.setDepositConfirmedAt(Instant.now());
        // Hold-fee (SDPurchase) — отдельно; здесь только факт залога в Кубышке.
        if (deal.getDepositHoldFeeStatus() == null || deal.getDepositHoldFeeStatus().isBlank()) {
            deal.setDepositHoldFeeStatus("pending");
        }
        deal.setDepositMethod("platform");
        dealRepository.saveAndFlush(deal);
        log.info("Deal {} deposit charged committed {} RUB periodPart={} order={}",
                dealId, charge, periodPart, paidOrderId);
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }
}
