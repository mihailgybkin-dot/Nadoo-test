package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.ChildTask;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.ChildTaskRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ChildTasksService {

    private final ChildTaskRepository childTaskRepository;
    private final UserRepository userRepository;
    private final WalletService walletService;
    private final NotificationService notificationService;
    private final PlatformFinanceProperties financeProperties;
    private final DealRepository dealRepository;
    private final EscrowPaymentService escrowPaymentService;

    public record FamilyPublishResult(ChildTask task, Map<String, Object> payment) {}

    @Transactional
    public Optional<FamilyPublishResult> create(UUID parentId, String description, BigDecimal rewardAmount, UUID childId,
                                      String taskMediaJson, String payMethod) {
        if (userRepository.findById(parentId).isEmpty()) {
            return Optional.empty();
        }
        Optional<User> childOpt = userRepository.findById(childId);
        if (childOpt.isEmpty()) {
            return Optional.empty();
        }
        User child = childOpt.get();
        if (child.getParentId() == null || !child.getParentId().equals(parentId)) {
            return Optional.empty();
        }
        rewardAmount = rewardAmount != null ? rewardAmount.setScale(2, java.math.RoundingMode.HALF_UP) : BigDecimal.ZERO;
        if (rewardAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        boolean cardRail = payMethod != null && "card".equalsIgnoreCase(payMethod.trim());
        var covered = financeProperties.familyCover(rewardAmount, cardRail);
        BigDecimal fee = covered.guestOrFamilyFeeRub();
        BigDecimal charge = covered.chargeRub();
        if (!cardPaymentsServiceHasPayout(child)) {
            return Optional.empty();
        }
        ChildTask t = ChildTask.builder()
                .parentId(parentId)
                .childId(childId)
                .description(description)
                .rewardAmount(rewardAmount)
                .status("pending_payment")
                .taskMediaJson(normalizeMediaJson(taskMediaJson))
                .build();
        t = childTaskRepository.save(t);
        Deal deal = Deal.builder()
                .dealType("family")
                .status("pending_escrow")
                .customerId(parentId)
                .executorId(childId)
                .totalAmountRub(charge)
                .escrowFirstPeriodRub(rewardAmount)
                .guestFeeRub(fee)
                .hostFeeRub(BigDecimal.ZERO.setScale(2, java.math.RoundingMode.HALF_UP))
                .paymentRail(cardRail ? RentalCardPaymentService.RAIL_PAYGINE : RentalCardPaymentService.RAIL_PAYGINE_SBP)
                .startedAt(Instant.now())
                .build();
        deal = dealRepository.save(deal);
        t.setDealId(deal.getId());
        childTaskRepository.save(t);
        escrowPaymentService.registerPendingEscrow(deal.getId(), parentId, childId, charge,
                BigDecimal.ZERO, rewardAmount, BigDecimal.ZERO);
        Optional<Map<String, Object>> pay = escrowPaymentService.initiateDealPayment(deal.getId(), parentId);
        if (pay.isEmpty()) {
            childTaskRepository.delete(t);
            dealRepository.delete(deal);
            return Optional.empty();
        }
        Map<String, Object> payment = new HashMap<>(pay.get());
        payment.put("deal_id", deal.getId().toString());
        payment.put("child_task_id", t.getId().toString());
        return Optional.of(new FamilyPublishResult(t, payment));
    }

    private boolean cardPaymentsServiceHasPayout(User child) {
        return child.getWalletCardLast4() != null && !child.getWalletCardLast4().isBlank()
                || (child.getChildPayoutDestination() != null && !child.getChildPayoutDestination().isBlank());
    }

    public Optional<ChildTask> get(UUID id) {
        return childTaskRepository.findById(id);
    }

    @Transactional
    public boolean response(UUID id, UUID userId, String body, String voiceUrl, String responseMediaJson) {
        Optional<ChildTask> opt = childTaskRepository.findById(id)
                .filter(t -> t.getChildId().equals(userId))
                .filter(t -> "pending".equals(t.getStatus()));
        if (opt.isEmpty()) {
            return false;
        }
        ChildTask t = opt.get();
        if (!hasAnyChildResponse(body, voiceUrl, responseMediaJson)) {
            return false;
        }
        t.setResponseBody(body != null ? body : "");
        t.setResponseVoiceUrl(voiceUrl);
        t.setResponseMediaJson(normalizeMediaJson(responseMediaJson));
        childTaskRepository.save(t);
        notificationService.notifyFamilyParentTaskResponse(t.getParentId(), t.getId());
        return true;
    }

    @Transactional
    public boolean confirm(UUID id, UUID userId) {
        Optional<ChildTask> opt = childTaskRepository.findById(id)
                .filter(t -> t.getParentId().equals(userId));
        if (opt.isEmpty()) {
            return false;
        }
        ChildTask t = opt.get();
        if (!"pending".equals(t.getStatus())) {
            return false;
        }
        if (!childSubmittedEvidence(t)) {
            return false;
        }
        if (t.getDealId() == null) {
            if (!walletService.settleChildTaskReward(t.getParentId(), t.getChildId(), t.getRewardAmount(), t.getId())) {
                return false;
            }
        } else {
            Deal deal = dealRepository.findById(t.getDealId()).orElse(null);
            if (deal == null || !escrowPaymentService.isEscrowHeld(deal.getId())) {
                return false;
            }
            // Холд → Кубышка, затем комиссия на ИП (чек родителю) и выплата ребёнку.
            if (RentalCardPaymentService.isPaygineRail(deal.getPaymentRail())
                    && !escrowPaymentService.materializeAuthorizedHoldToPiggy(deal.getId())) {
                return false;
            }
            BigDecimal reward = t.getRewardAmount().setScale(2, java.math.RoundingMode.HALF_UP);
            BigDecimal fee = deal.getGuestFeeRub() != null ? deal.getGuestFeeRub() : financeProperties.familyFeeOf(reward);
            if (fee.compareTo(BigDecimal.ZERO) > 0
                    && !escrowPaymentService.capturePayginePlatformFeesAmount(deal, fee)) {
                return false;
            }
            if (!escrowPaymentService.payoutHeldNoCommission(deal.getId(), t.getChildId(), reward,
                    com.solvehelp.platform.payment.PaygineKubyshkaEscrowProvider.uniqueKey(deal.getId(), "fam"))) {
                return false;
            }
            deal.setStatus("completed");
            deal.setCompletedAt(Instant.now());
            dealRepository.save(deal);
        }
        t.setStatus("completed");
        t.setCompletedAt(Instant.now());
        childTaskRepository.save(t);
        BigDecimal gross = t.getRewardAmount().setScale(2, java.math.RoundingMode.HALF_UP);
        notificationService.notifyFamilyChildTaskConfirmed(t.getChildId(), t.getId(), gross);
        return true;
    }

    @Transactional
    public boolean decline(UUID id, UUID userId) {
        Optional<ChildTask> opt = childTaskRepository.findById(id)
                .filter(t -> t.getChildId().equals(userId))
                .filter(t -> "pending".equals(t.getStatus()))
                .filter(t -> !childSubmittedEvidence(t));
        if (opt.isEmpty()) {
            return false;
        }
        ChildTask t = opt.get();
        if (t.getDealId() != null) {
            Deal deal = dealRepository.findById(t.getDealId()).orElse(null);
            if (deal != null && !"cancelled".equals(deal.getStatus())) {
                deal.setTaskCancelPenaltyRub(BigDecimal.ZERO.setScale(2, java.math.RoundingMode.HALF_UP));
                deal.setStatus("cancelled");
                deal.setCompletedAt(Instant.now());
                dealRepository.save(deal);
                escrowPaymentService.settlePaygineCancelKeepFeesAndRefundAsync(deal.getId());
            }
        } else if (!walletService.declineChildTaskAndRelease(t.getParentId(), t.getRewardAmount(), t.getId())) {
            return false;
        }
        t.setStatus("declined");
        t.setDeclinedAt(Instant.now());
        childTaskRepository.save(t);
        return true;
    }

    public List<ChildTask> listForUser(UUID userId) {
        return childTaskRepository.findByParentIdOrChildId(userId, userId);
    }

    private static String normalizeMediaJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        return "[]".equals(s) ? null : s;
    }

    private static boolean hasAnyChildResponse(String body, String voiceUrl, String mediaJson) {
        if (body != null && !body.trim().isEmpty()) {
            return true;
        }
        if (voiceUrl != null && !voiceUrl.isBlank()) {
            return true;
        }
        if (mediaJson == null || mediaJson.isBlank()) {
            return false;
        }
        String m = mediaJson.trim();
        return !"[]".equals(m);
    }

    private static boolean childSubmittedEvidence(ChildTask t) {
        if (t.getResponseBody() != null && !t.getResponseBody().trim().isEmpty()) {
            return true;
        }
        if (t.getResponseVoiceUrl() != null && !t.getResponseVoiceUrl().isBlank()) {
            return true;
        }
        String mj = t.getResponseMediaJson();
        return mj != null && !mj.isBlank() && !"[]".equals(mj.trim());
    }
}
