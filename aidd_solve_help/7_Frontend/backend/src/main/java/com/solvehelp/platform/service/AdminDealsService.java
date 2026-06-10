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
    private final DemoWalletService demoWalletService;
    private final DealsService dealsService;
    private final AdminAuditService adminAuditService;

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
            BigDecimal total = nz(d.getTotalAmountRub());
            BigDecimal deposit = nz(d.getEscrowDepositRub());
            if ("none".equals(refundMode)) {
                // no refund
            } else if ("deposit_only".equals(refundMode)) {
                if (d.getTenantId() != null && deposit.compareTo(BigDecimal.ZERO) > 0) {
                    demoWalletService.releaseRentalDepositToTenant(
                            d.getTenantId(), deposit, d.getId(), d.getRentalListingId(),
                            "Админ: возврат залога — " + reason);
                    amountMoved = deposit;
                }
            } else {
                if (d.getTenantId() != null && total.compareTo(BigDecimal.ZERO) > 0) {
                    demoWalletService.releaseRentalEscrowFullRefundToTenant(
                            d.getTenantId(), total, d.getId(), d.getRentalListingId(),
                            "Админ: полный возврат — " + reason);
                    amountMoved = total;
                }
            }
        } else if ("task".equals(d.getDealType()) && d.getCustomerId() != null && d.getTaskListingId() != null) {
            if (!"none".equals(refundMode)) {
                TaskListing t = taskListingRepository.findById(d.getTaskListingId()).orElse(null);
                BigDecimal reward = t != null ? nz(t.getRewardAmount()) : BigDecimal.ZERO;
                if (reward.compareTo(BigDecimal.ZERO) > 0) {
                    demoWalletService.unfreezeTaskEscrow(d.getCustomerId(), reward, d.getTaskListingId(),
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
            d.setStatus("completed");
            d.setCompletedAt(Instant.now());
            Deal saved = dealRepository.save(d);
            adminAuditService.log(adminId, "deal_complete_rental", dealId, d.getTenantId(), null, reason, null);
            return Optional.of(saved);
        }
        return Optional.empty();
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }
}
