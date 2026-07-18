package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.web.admin.AdminDealMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AdminDealsService {

    private final DealRepository dealRepository;
    private final TaskListingRepository taskListingRepository;
    private final WalletService walletService;
    private final DealsService dealsService;
    private final AdminAuditService adminAuditService;
    private final NotificationService notificationService;

    public Map<String, Object> list(String status, String dealType, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        String st = status != null ? status.trim() : "";
        String dt = dealType != null ? dealType.trim() : "";
        Page<Deal> result = dealRepository.findAdminFiltered(
                st.isEmpty() ? null : st,
                dt.isEmpty() ? null : dt,
                PageRequest.of(p, s));
        List<Map<String, Object>> items = result.getContent().stream()
                .map(AdminDealMapper::toSummary)
                .toList();
        Map<String, Object> out = new HashMap<>();
        out.put("items", items);
        out.put("page", p);
        out.put("size", s);
        out.put("total", result.getTotalElements());
        out.put("total_pages", result.getTotalPages());
        return out;
    }

    public Optional<Map<String, Object>> detail(UUID dealId) {
        return dealRepository.findById(dealId).map(AdminDealMapper::toDetail);
    }

    /**
     * Остаток заморозки арендатора по сделке аренды с учётом уже выполненных выплат:
     * до выплаты первого периода — вся сумма брони; после — залог (+ доставка, если не выплачена).
     */
    private static BigDecimal rentalFrozenRemaining(Deal d) {
        if (!d.isFirstPeriodPaidToLandlord()) {
            return nz(d.getTotalAmountRub());
        }
        BigDecimal remaining = nz(d.getEscrowDepositRub());
        if (!d.isDeliveryFeePaidToLandlord()) {
            remaining = remaining.add(nz(d.getDeliveryFeeRub()));
        }
        return remaining.setScale(2, RoundingMode.HALF_UP);
    }

    @Transactional
    public Optional<Deal> adminCancel(UUID adminId, UUID dealId, String refund, String reason) {
        if (reason == null || reason.trim().isEmpty()) {
            return Optional.empty();
        }
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || "cancelled".equals(d.getStatus()) || "completed".equals(d.getStatus())) {
            return Optional.empty();
        }
        String refundMode = refund != null ? refund.trim().toLowerCase() : "full";
        BigDecimal amountMoved = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        if ("rental".equals(d.getDealType())) {
            // Возврат считается от ФАКТИЧЕСКИ замороженного остатка, а не от полной суммы брони.
            BigDecimal frozenRemaining = rentalFrozenRemaining(d);
            BigDecimal deposit = nz(d.getEscrowDepositRub()).min(frozenRemaining);
            if ("none".equals(refundMode)) {
                // no refund
            } else if ("deposit_only".equals(refundMode)) {
                if (d.getTenantId() != null && deposit.compareTo(BigDecimal.ZERO) > 0) {
                    walletService.releaseRentalDepositToTenant(
                            d.getTenantId(), deposit, d.getId(), d.getRentalListingId(),
                            "Админ: возврат залога — " + reason);
                    amountMoved = deposit;
                }
            } else {
                if (d.getTenantId() != null && frozenRemaining.compareTo(BigDecimal.ZERO) > 0) {
                    walletService.releaseRentalEscrowFullRefundToTenant(
                            d.getTenantId(), frozenRemaining, d.getId(), d.getRentalListingId(),
                            "Админ: возврат остатка заморозки — " + reason);
                    amountMoved = frozenRemaining;
                }
            }
        } else if ("task".equals(d.getDealType()) && d.getCustomerId() != null && d.getTaskListingId() != null) {
            if (!"none".equals(refundMode)) {
                TaskListing t = taskListingRepository.findById(d.getTaskListingId()).orElse(null);
                BigDecimal reward = t != null ? nz(t.getRewardAmount()) : BigDecimal.ZERO;
                if (reward.compareTo(BigDecimal.ZERO) > 0) {
                    walletService.unfreezeTaskEscrow(d.getCustomerId(), reward, d.getTaskListingId(),
                            "Админ: возврат эскроу — " + reason);
                    amountMoved = reward;
                }
            }
        }

        d.setStatus("cancelled");
        d.setCompletedAt(Instant.now());
        Deal saved = dealRepository.save(d);
        adminAuditService.log(adminId, "deal_cancel_" + refundMode, dealId, null, amountMoved, reason, null);
        return Optional.of(saved);
    }

    @Transactional
    public Optional<Deal> adminComplete(UUID adminId, UUID dealId, String reason) {
        if (reason == null || reason.trim().isEmpty()) {
            return Optional.empty();
        }
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || "cancelled".equals(d.getStatus()) || "completed".equals(d.getStatus())) {
            return Optional.empty();
        }
        if ("task".equals(d.getDealType()) && d.getCustomerId() != null) {
            if (!"pending_payment".equals(d.getStatus())) {
                d.setStatus("pending_payment");
                dealRepository.save(d);
            }
            DealsService.TaskDealCompletionResult r = dealsService.completeTaskDeal(dealId, d.getCustomerId());
            if (r != DealsService.TaskDealCompletionResult.SUCCESS) {
                return Optional.empty();
            }
            Deal saved = dealRepository.findById(dealId).orElse(d);
            adminAuditService.log(adminId, "deal_complete", dealId, d.getCustomerId(), null, reason, null);
            return Optional.of(saved);
        }
        if ("rental".equals(d.getDealType())) {
            // Корректное завершение: выплата арендодателю причитающегося (первый период/доставка,
            // если ещё не выплачены) и возврат залога арендатору.
            BigDecimal paidOut = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            if (d.getTenantId() != null && d.getLandlordId() != null) {
                BigDecimal rentDue = !d.isFirstPeriodPaidToLandlord()
                        ? nz(d.getEscrowFirstPeriodRub()) : BigDecimal.ZERO;
                BigDecimal deliveryDue = !d.isDeliveryFeePaidToLandlord()
                        ? nz(d.getDeliveryFeeRub()) : BigDecimal.ZERO;
                if (rentDue.add(deliveryDue).compareTo(BigDecimal.ZERO) > 0) {
                    boolean ok = walletService.payLandlordFromRentalFrozenSplit(
                            d.getTenantId(), d.getLandlordId(), rentDue, deliveryDue,
                            d.getId(), d.getRentalListingId(), "Админ: завершение аренды — " + reason);
                    if (ok) {
                        d.setFirstPeriodPaidToLandlord(true);
                        d.setDeliveryFeePaidToLandlord(true);
                        paidOut = rentDue.add(deliveryDue);
                    }
                }
                BigDecimal deposit = nz(d.getEscrowDepositRub());
                if (deposit.compareTo(BigDecimal.ZERO) > 0) {
                    walletService.releaseRentalDepositToTenant(
                            d.getTenantId(), deposit, d.getId(), d.getRentalListingId(),
                            "Админ: возврат залога при завершении — " + reason);
                }
            }
            d.setStatus("completed");
            d.setCompletedAt(Instant.now());
            d.setRentalNextChargeAt(null);
            Deal saved = dealRepository.save(d);
            adminAuditService.log(adminId, "deal_complete_rental", dealId, d.getTenantId(), paidOut, reason, null);
            return Optional.of(saved);
        }
        return Optional.empty();
    }

    /**
     * Решение спора администратором.
     *
     * @param resolution refund_initiator (возврат средств плательщику: арендатору/заказчику) |
     *                   payout_respondent (выплата получателю: арендодателю/исполнителю, для аренды —
     *                   включая компенсацию из залога) |
     *                   rejected (спор отклонён, сделка возвращается в прежний статус)
     */
    @Transactional
    public Optional<Deal> resolveDispute(UUID adminId, UUID dealId, String resolution, String comment) {
        if (resolution == null || resolution.isBlank()) {
            return Optional.empty();
        }
        String res = resolution.trim().toLowerCase();
        if (!List.of("refund_initiator", "payout_respondent", "rejected").contains(res)) {
            return Optional.empty();
        }
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !"dispute".equals(d.getStatus())) {
            return Optional.empty();
        }
        String cmt = comment != null && !comment.isBlank() ? comment.trim() : "";

        if ("rejected".equals(res)) {
            d.setStatus(d.getStatusBeforeDispute() != null ? d.getStatusBeforeDispute() : "active");
        } else if ("rental".equals(d.getDealType())) {
            if ("refund_initiator".equals(res)) {
                // В пользу арендатора: возврат всего замороженного остатка.
                BigDecimal frozenRemaining = rentalFrozenRemaining(d);
                if (d.getTenantId() != null && frozenRemaining.compareTo(BigDecimal.ZERO) > 0) {
                    walletService.releaseRentalEscrowFullRefundToTenant(
                            d.getTenantId(), frozenRemaining, d.getId(), d.getRentalListingId(),
                            "Решение спора: возврат арендатору" + (cmt.isEmpty() ? "" : " — " + cmt));
                }
                d.setStatus("cancelled");
            } else {
                // В пользу арендодателя: причитающиеся аренда/доставка + компенсация из залога.
                if (d.getTenantId() != null && d.getLandlordId() != null) {
                    BigDecimal rentDue = !d.isFirstPeriodPaidToLandlord()
                            ? nz(d.getEscrowFirstPeriodRub()) : BigDecimal.ZERO;
                    BigDecimal deliveryDue = !d.isDeliveryFeePaidToLandlord()
                            ? nz(d.getDeliveryFeeRub()) : BigDecimal.ZERO;
                    if (rentDue.add(deliveryDue).compareTo(BigDecimal.ZERO) > 0
                            && walletService.payLandlordFromRentalFrozenSplit(
                            d.getTenantId(), d.getLandlordId(), rentDue, deliveryDue,
                            d.getId(), d.getRentalListingId(), "Решение спора в пользу арендодателя")) {
                        d.setFirstPeriodPaidToLandlord(true);
                        d.setDeliveryFeePaidToLandlord(true);
                    }
                    BigDecimal deposit = nz(d.getEscrowDepositRub());
                    if (deposit.compareTo(BigDecimal.ZERO) > 0) {
                        walletService.payDepositCompensationToLandlord(
                                d.getTenantId(), d.getLandlordId(), deposit,
                                d.getId(), d.getRentalListingId(),
                                "Решение спора: компенсация из залога" + (cmt.isEmpty() ? "" : " — " + cmt));
                    }
                }
                d.setStatus("completed");
            }
            d.setCompletedAt(Instant.now());
            d.setRentalNextChargeAt(null);
        } else if ("task".equals(d.getDealType())) {
            TaskListing t = d.getTaskListingId() != null
                    ? taskListingRepository.findById(d.getTaskListingId()).orElse(null) : null;
            BigDecimal reward = t != null ? nz(t.getRewardAmount()) : BigDecimal.ZERO;
            if ("refund_initiator".equals(res)) {
                // В пользу заказчика: возврат эскроу.
                if (d.getCustomerId() != null && reward.compareTo(BigDecimal.ZERO) > 0) {
                    walletService.unfreezeTaskEscrow(d.getCustomerId(), reward, d.getTaskListingId(),
                            "Решение спора: возврат эскроу заказчику" + (cmt.isEmpty() ? "" : " — " + cmt));
                }
                d.setStatus("cancelled");
            } else {
                // В пользу исполнителя: выплата вознаграждения (с комиссией платформы).
                if (d.getCustomerId() != null && d.getExecutorId() != null
                        && reward.compareTo(BigDecimal.ZERO) > 0) {
                    walletService.payExecutorFromTaskEscrow(
                            d.getCustomerId(), d.getExecutorId(), reward,
                            d.getId(), d.getTaskListingId(),
                            "Решение спора: оплата исполнителю",
                            "Решение спора: вознаграждение");
                }
                d.setStatus("completed");
            }
            d.setCompletedAt(Instant.now());
        } else {
            return Optional.empty();
        }

        d.setDisputeResolvedAt(Instant.now());
        d.setDisputeResolution(res);
        d.setDisputeResolutionComment(cmt.isEmpty() ? null : cmt);
        Deal saved = dealRepository.save(d);
        adminAuditService.log(adminId, "dispute_" + res, dealId, d.getDisputeOpenedBy(), null,
                cmt.isEmpty() ? "Решение спора" : cmt, null);

        String text = switch (res) {
            case "refund_initiator" -> "Спор решён: средства возвращены плательщику.";
            case "payout_respondent" -> "Спор решён: выплата произведена второй стороне.";
            default -> "Спор отклонён: сделка продолжается в прежнем статусе.";
        };
        for (UUID uid : new UUID[]{d.getTenantId(), d.getLandlordId(), d.getCustomerId(), d.getExecutorId()}) {
            if (uid != null) {
                notificationService.notifyDisputeResolved(uid, d.getId(), text);
            }
        }
        return Optional.of(saved);
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }
}
