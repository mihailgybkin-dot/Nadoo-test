package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DepositPenaltyClaim;
import com.solvehelp.platform.payment.SberNominalAccountClient;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.DepositPenaltyClaimRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

/**
 * Претензии по залогу аренды и частичное раскрытие (штраф арендодателю + возврат остатка арендатору).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DepositPenaltyService {

    public static final List<String> OPEN_STATUSES = List.of("open", "accepted");

    private final DepositPenaltyClaimRepository claimRepository;
    private final DealRepository dealRepository;
    private final DealEscrowRepository dealEscrowRepository;
    private final WalletService walletService;
    private final EscrowPaymentService escrowPaymentService;
    private final SberNominalAccountClient sberClient;
    private final BeneficiaryService beneficiaryService;

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listForDeal(UUID dealId, UUID userId) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !isParty(d, userId)) {
            return List.of();
        }
        return claimRepository.findByDealIdOrderByCreatedAtDesc(dealId).stream()
                .map(this::toMap)
                .toList();
    }

    /**
     * Арендодатель подаёт претензию в окне инспекции / после возврата.
     */
    @Transactional
    public Optional<Map<String, Object>> openClaim(UUID dealId, UUID landlordId, Map<String, Object> body) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !"rental".equals(d.getDealType())) {
            return Optional.of(err("not_found", "Сделка аренды не найдена."));
        }
        if (!landlordId.equals(d.getLandlordId())) {
            return Optional.of(err("forbidden", "Претензию может подать только арендодатель."));
        }
        if (claimRepository.existsByDealIdAndStatusIn(dealId, OPEN_STATUSES)) {
            return Optional.of(err("already_open", "По этой сделке уже есть открытая претензия."));
        }
        BigDecimal deposit = nz(d.getEscrowDepositRub());
        if (deposit.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.of(err("no_deposit", "Залог по сделке отсутствует."));
        }
        BigDecimal amount = parseAmount(body.get("amount_rub"));
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.of(err("invalid_amount", "Укажите сумму удержания из залога."));
        }
        if (amount.compareTo(deposit) > 0) {
            return Optional.of(err("amount_too_high", "Сумма не может превышать залог "
                    + deposit.toPlainString() + " ₽."));
        }
        String reason = str(body.get("reason"));
        if (reason.length() < 10) {
            return Optional.of(err("invalid_reason", "Опишите повреждения/нарушения (минимум 10 символов)."));
        }
        @SuppressWarnings("unchecked")
        List<String> evidence = body.get("evidence_urls") instanceof List<?> list
                ? list.stream().map(Object::toString).filter(s -> !s.isBlank()).toList()
                : List.of();

        Instant now = Instant.now();
        DepositPenaltyClaim claim = DepositPenaltyClaim.builder()
                .id(UUID.randomUUID())
                .dealId(dealId)
                .claimantUserId(landlordId)
                .respondentUserId(d.getTenantId())
                .claimedAmountRub(amount.setScale(2, RoundingMode.HALF_UP))
                .reason(reason)
                .evidenceUrls(evidence.isEmpty() ? null : evidence)
                .status("open")
                .createdAt(now)
                .updatedAt(now)
                .build();
        claimRepository.save(claim);

        if (!"dispute".equals(d.getStatus())) {
            d.setStatusBeforeDispute(d.getStatus());
            d.setStatus("dispute");
            d.setDisputeOpenedAt(now);
            d.setDisputeOpenedBy(landlordId);
            dealRepository.save(d);
        }

        Map<String, Object> ok = toMap(claim);
        ok.put("ok", true);
        ok.put("message", "Претензия создана. Арендатор может согласиться или оспорить; иначе решит поддержка.");
        return Optional.of(ok);
    }

    /**
     * Арендатор принимает претензию → частичное раскрытие.
     */
    @Transactional
    public Optional<Map<String, Object>> acceptClaim(UUID claimId, UUID tenantId) {
        DepositPenaltyClaim claim = claimRepository.findById(claimId).orElse(null);
        if (claim == null) {
            return Optional.of(err("not_found", "Претензия не найдена."));
        }
        if (!tenantId.equals(claim.getRespondentUserId())) {
            return Optional.of(err("forbidden", "Принять претензию может только арендатор."));
        }
        if (!"open".equals(claim.getStatus())) {
            return Optional.of(err("invalid_status", "Претензия уже обработана."));
        }
        return resolveClaim(claim, tenantId, claim.getClaimedAmountRub(), "accepted",
                "Арендатор согласился с удержанием из залога");
    }

    /**
     * Админ / арбитр: утвердить сумму (может быть меньше заявленной) и раскрыть.
     */
    @Transactional
    public Optional<Map<String, Object>> resolveByAdmin(UUID claimId, UUID adminId,
                                                        BigDecimal approvedAmount, String comment) {
        DepositPenaltyClaim claim = claimRepository.findById(claimId).orElse(null);
        if (claim == null) {
            return Optional.of(err("not_found", "Претензия не найдена."));
        }
        if (!OPEN_STATUSES.contains(claim.getStatus()) && !"open".equals(claim.getStatus())) {
            return Optional.of(err("invalid_status", "Претензия уже обработана."));
        }
        Deal d = dealRepository.findById(claim.getDealId()).orElse(null);
        if (d == null) {
            return Optional.of(err("not_found", "Сделка не найдена."));
        }
        BigDecimal amount = approvedAmount != null ? approvedAmount : claim.getClaimedAmountRub();
        amount = amount.max(BigDecimal.ZERO).min(nz(d.getEscrowDepositRub())).setScale(2, RoundingMode.HALF_UP);
        return resolveClaim(claim, adminId, amount, "resolved",
                comment != null && !comment.isBlank() ? comment : "Решение поддержки по залогу");
    }

    @Transactional
    public Optional<Map<String, Object>> rejectClaim(UUID claimId, UUID actorId, boolean asAdmin, String comment) {
        DepositPenaltyClaim claim = claimRepository.findById(claimId).orElse(null);
        if (claim == null) {
            return Optional.of(err("not_found", "Претензия не найдена."));
        }
        Deal d = dealRepository.findById(claim.getDealId()).orElse(null);
        if (d == null) {
            return Optional.of(err("not_found", "Сделка не найдена."));
        }
        if (!asAdmin && !actorId.equals(claim.getRespondentUserId())) {
            return Optional.of(err("forbidden", "Отклонить может арендатор (оспорить) или админ."));
        }
        if (!"open".equals(claim.getStatus())) {
            return Optional.of(err("invalid_status", "Претензия уже обработана."));
        }
        Instant now = Instant.now();
        claim.setStatus(asAdmin ? "rejected" : "open"); // tenant dispute keeps open for admin
        if (asAdmin) {
            claim.setStatus("rejected");
            claim.setResolvedBy(actorId);
            claim.setResolvedAt(now);
            claim.setResolutionComment(comment);
            claim.setApprovedAmountRub(BigDecimal.ZERO);
            // full deposit back to tenant
            if (d.getTenantId() != null && nz(d.getEscrowDepositRub()).compareTo(BigDecimal.ZERO) > 0) {
                walletService.releaseRentalDepositToTenant(
                        d.getTenantId(), d.getEscrowDepositRub(), d.getId(), d.getRentalListingId(),
                        "Возврат залога: претензия отклонена");
                escrowPaymentService.refundHeldEscrow(d.getId(), d.getEscrowDepositRub(),
                        "Deposit claim rejected — full refund");
            }
            if ("dispute".equals(d.getStatus())) {
                d.setStatus(d.getStatusBeforeDispute() != null ? d.getStatusBeforeDispute() : "completed");
                d.setDisputeResolvedAt(now);
                d.setDisputeResolution("rejected");
                dealRepository.save(d);
            }
        } else {
            claim.setResolutionComment(comment != null ? comment : "Арендатор оспорил претензию");
            // leave in dispute for admin
        }
        claim.setUpdatedAt(now);
        claimRepository.save(claim);
        Map<String, Object> m = toMap(claim);
        m.put("ok", true);
        m.put("message", asAdmin
                ? "Претензия отклонена, залог возвращён арендатору."
                : "Претензия оспорена — ожидает решения поддержки.");
        return Optional.of(m);
    }

    private Optional<Map<String, Object>> resolveClaim(DepositPenaltyClaim claim, UUID resolverId,
                                                       BigDecimal approved, String status, String comment) {
        Deal d = dealRepository.findById(claim.getDealId()).orElse(null);
        if (d == null || d.getTenantId() == null || d.getLandlordId() == null) {
            return Optional.of(err("not_found", "Сделка не найдена."));
        }
        BigDecimal deposit = nz(d.getEscrowDepositRub());
        BigDecimal penalty = approved.max(BigDecimal.ZERO).min(deposit).setScale(2, RoundingMode.HALF_UP);
        BigDecimal refund = deposit.subtract(penalty).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);

        // 1) Wallet mirror
        if (penalty.compareTo(BigDecimal.ZERO) > 0) {
            boolean ok = walletService.payDepositCompensationToLandlord(
                    d.getTenantId(), d.getLandlordId(), penalty,
                    d.getId(), d.getRentalListingId(), comment, claim.getId());
            if (!ok) {
                return Optional.of(err("wallet_error", "Не удалось удержать сумму из замороженного залога."));
            }
        }
        if (refund.compareTo(BigDecimal.ZERO) > 0) {
            walletService.releaseRentalDepositToTenant(
                    d.getTenantId(), refund, d.getId(), d.getRentalListingId(),
                    "Возврат остатка залога после удержания");
        }

        // 2) Bank partial disclosure (if escrow held)
        dealEscrowRepository.findByDealId(d.getId()).ifPresent(escrow -> {
            if (!"held".equals(escrow.getStatus())) {
                return;
            }
            String sberBenId = beneficiaryService.sberBeneficiaryId(d.getTenantId()).orElse(null);
            // В схеме Бенефициар—Заказчик бенефициар = арендатор (владелец залога).
            // PAYMENT части — арендодателю через реквизиты в confirmstep; REFUND — остаток арендатору.
            if (sberClient.isConfigured() || sberClient.isStubMode()) {
                String landlordBen = beneficiaryService.sberBeneficiaryId(d.getLandlordId()).orElse(null);
                sberClient.executePartial(
                        escrow.getExternalDealId() != null ? escrow.getExternalDealId() : d.getId().toString(),
                        sberBenId != null ? sberBenId : d.getTenantId().toString(),
                        penalty,
                        refund,
                        BigDecimal.ZERO,
                        beneficiaryService.sberPayerProfile(d.getLandlordId()).orElse(null));
                if (landlordBen != null && penalty.compareTo(BigDecimal.ZERO) > 0) {
                    log.info("Deposit partial: penalty {} to landlord beneficiary {}, refund {} to tenant",
                            penalty, landlordBen, refund);
                }
            }
            BigDecimal settled = nz(escrow.getSettledGrossRub()).add(penalty);
            escrow.setSettledGrossRub(settled);
            if (refund.compareTo(BigDecimal.ZERO) <= 0 && settled.compareTo(escrow.getAmountRub()) >= 0) {
                escrow.setStatus("settled");
                escrow.setSettledAt(Instant.now());
            } else if (refund.compareTo(BigDecimal.ZERO) > 0) {
                escrow.setStatus("refunded");
                escrow.setRefundedAt(Instant.now());
            }
            dealEscrowRepository.save(escrow);
        });

        Instant now = Instant.now();
        claim.setStatus(status);
        claim.setApprovedAmountRub(penalty);
        claim.setResolvedBy(resolverId);
        claim.setResolvedAt(now);
        claim.setResolutionComment(comment);
        claim.setUpdatedAt(now);
        claimRepository.save(claim);

        d.setStatus("completed");
        d.setCompletedAt(now);
        d.setDisputeResolvedAt(now);
        d.setDisputeResolution("deposit_partial");
        d.setDisputeResolutionComment(comment);
        dealRepository.save(d);

        Map<String, Object> m = toMap(claim);
        m.put("ok", true);
        m.put("penalty_rub", penalty.toPlainString());
        m.put("refund_rub", refund.toPlainString());
        m.put("message", "Залог раскрыт: удержание " + penalty.toPlainString()
                + " ₽ арендодателю, возврат " + refund.toPlainString() + " ₽ арендатору.");
        return Optional.of(m);
    }

    private boolean isParty(Deal d, UUID userId) {
        return userId != null && (userId.equals(d.getTenantId()) || userId.equals(d.getLandlordId())
                || userId.equals(d.getCustomerId()) || userId.equals(d.getExecutorId()));
    }

    private Map<String, Object> toMap(DepositPenaltyClaim c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId().toString());
        m.put("deal_id", c.getDealId().toString());
        m.put("status", c.getStatus());
        m.put("claimed_amount_rub", c.getClaimedAmountRub().toPlainString());
        if (c.getApprovedAmountRub() != null) {
            m.put("approved_amount_rub", c.getApprovedAmountRub().toPlainString());
        }
        m.put("reason", c.getReason());
        m.put("evidence_urls", c.getEvidenceUrls() != null ? c.getEvidenceUrls() : List.of());
        m.put("created_at", c.getCreatedAt() != null ? c.getCreatedAt().toString() : null);
        m.put("resolved_at", c.getResolvedAt() != null ? c.getResolvedAt().toString() : null);
        m.put("resolution_comment", c.getResolutionComment());
        return m;
    }

    private static Map<String, Object> err(String code, String message) {
        return Map.of("error", code, "message", message);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    private static String str(Object v) {
        return v != null ? v.toString().trim() : "";
    }

    private static BigDecimal parseAmount(Object v) {
        if (v == null) return null;
        try {
            return new BigDecimal(v.toString().replace(',', '.').trim());
        } catch (Exception e) {
            return null;
        }
    }
}
