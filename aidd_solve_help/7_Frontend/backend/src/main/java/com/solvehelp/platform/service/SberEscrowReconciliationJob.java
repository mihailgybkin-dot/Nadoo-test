package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.payment.SberNominalAccountClient;
import com.solvehelp.platform.repository.DealEscrowRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Периодическая сверка статусов сделок эскроу со Сбером + обработка refund-транзакций.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SberEscrowReconciliationJob {

    private final DealEscrowRepository dealEscrowRepository;
    private final SberNominalAccountClient sberClient;
    private final EscrowPaymentService escrowPaymentService;

    @Scheduled(fixedDelayString = "${app.escrow.sber.reconcile-ms:120000}")
    @Transactional
    public void reconcileHeldDeals() {
        if (!sberClient.isConfigured() && !sberClient.isStubMode()) {
            return;
        }
        List<DealEscrow> held = dealEscrowRepository.findByStatus("held");
        for (DealEscrow escrow : held) {
            if (escrow.getExternalDealId() == null || escrow.getExternalDealId().isBlank()) {
                continue;
            }
            if (escrow.getExternalDealId().startsWith("sber-stub-")) {
                continue;
            }
            if (escrow.getSberIdentifiedTxId() == null || escrow.getSberIdentifiedTxId().isBlank()) {
                String payId = escrow.getExternalPaymentId();
                if (payId != null && !payId.startsWith("wallet-")) {
                    escrowPaymentService.tryIdentifyAcquiringPayment(escrow, payId);
                }
            }
            try {
                sberClient.getDeal(escrow.getExternalDealId()).ifPresent(deal -> {
                    String st = deal.status() != null ? deal.status().toUpperCase() : "";
                    if ("DONE".equals(st) || "SETTLED".equals(st)) {
                        escrow.setStatus("settled");
                        dealEscrowRepository.save(escrow);
                        log.info("Reconcile: deal_escrow {} marked settled from Sber status {}", escrow.getDealId(), st);
                    } else if ("ERROR".equals(st) || "CANCELLED".equals(st) || "INTERRUPTED".equals(st)) {
                        log.warn("Reconcile: Sber deal {} status {} for platform deal {}",
                                escrow.getExternalDealId(), st, escrow.getDealId());
                    }
                });
            } catch (Exception e) {
                log.warn("Reconcile failed for deal {}: {}", escrow.getDealId(), e.getMessage());
            }
        }
        try {
            sberClient.listRefundTransactions().ifPresent(node ->
                    log.info("Sber refunds poll: {} chars", node.toString().length()));
        } catch (Exception e) {
            log.debug("Sber refunds poll skipped: {}", e.getMessage());
        }
    }
}
