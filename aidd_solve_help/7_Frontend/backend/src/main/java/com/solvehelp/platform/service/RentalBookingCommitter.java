package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Короткие TX для брони аренды: сделка и pending escrow коммитятся до Register/Debit.
 * Иначе внешний {@code @Transactional} на createDeal держит row-lock на deals/escrow
 * через весь Paygine HTTP (как было у залога до NOT_SUPPORTED) — туннель/таймаут
 * даёт «Платёжный сервис сейчас недоступен», чаще на большей сумме (duration &gt; 1).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RentalBookingCommitter {

    private final DealRepository dealRepository;
    private final DealEscrowRepository dealEscrowRepository;
    private final EscrowPaymentService escrowPaymentService;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Deal savePendingEscrowBooking(Deal deal, UUID payerUserId, BigDecimal total,
                                         BigDecimal rentTotal, BigDecimal deliveryFee) {
        Deal saved = dealRepository.save(deal);
        escrowPaymentService.registerPendingEscrow(
                saved.getId(), payerUserId, payerUserId, total, BigDecimal.ZERO, rentTotal, deliveryFee);
        saved.setStatus("pending_escrow");
        return dealRepository.save(saved);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Deal saveAndRun(Deal deal, Consumer<Deal> afterSave) {
        Deal saved = dealRepository.save(deal);
        if (afterSave != null) {
            afterSave.accept(saved);
        }
        return dealRepository.findById(saved.getId()).orElse(saved);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void deleteDeal(UUID dealId) {
        if (dealId == null) {
            return;
        }
        dealEscrowRepository.findByDealId(dealId).ifPresent(dealEscrowRepository::delete);
        dealRepository.findById(dealId).ifPresent(d -> {
            log.info("Rental booking rollback delete deal {}", dealId);
            dealRepository.delete(d);
        });
    }
}
