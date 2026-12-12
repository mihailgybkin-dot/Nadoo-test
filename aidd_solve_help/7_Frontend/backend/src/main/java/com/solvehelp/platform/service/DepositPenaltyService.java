package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealChat;
import com.solvehelp.platform.domain.DepositPenaltyClaim;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.SupportIncident;
import com.solvehelp.platform.domain.UserDisciplineEvent;
import com.solvehelp.platform.domain.UserDisciplineState;
import com.solvehelp.platform.payment.PaygineFeeMath;
import com.solvehelp.platform.payment.PaygineKubyshkaEscrowProvider;
import com.solvehelp.platform.payment.SberNominalAccountClient;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.DepositPenaltyClaimRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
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

    public static final List<String> OPEN_STATUSES = List.of("open", "countered", "accepted", "disputed");

    private final DepositPenaltyClaimRepository claimRepository;
    private final DealRepository dealRepository;
    private final DealEscrowRepository dealEscrowRepository;
    private final WalletService walletService;
    private final EscrowPaymentService escrowPaymentService;
    private final RentalCardPaymentService rentalCardPaymentService;
    private final SberNominalAccountClient sberClient;
    private final BeneficiaryService beneficiaryService;
    private final ChatService chatService;
    private final RentalListingRepository rentalListingRepository;
    private final ClientErrorReportService clientErrorReportService;
    private final DisciplineService disciplineService;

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

    /** Админ: все претензии по сделке без проверки стороны. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listForAdmin(UUID dealId) {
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
        if (!"return_requested".equals(d.getStatus())) {
            return Optional.of(err("too_early",
                    "Частичный возврат залога доступен только перед подписанием акта возврата."));
        }
        if ("cash".equalsIgnoreCase(d.getDepositMethod())) {
            return Optional.of(err("cash_deposit_no_platform_claim",
                    "При наличном залоге претензия через платформу недоступна."));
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
            reason = "Частичный возврат залога при завершении аренды.";
        }
        @SuppressWarnings("unchecked")
        List<String> evidence = body.get("evidence_urls") instanceof List<?> list
                ? list.stream().map(Object::toString).filter(s -> !s.isBlank()).toList()
                : List.of();
        if (evidence.isEmpty()) {
            return Optional.of(err("photos_required",
                    "Прикрепите фото повреждений. Без фото частичный возврат недоступен."));
        }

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
                .offerSide("landlord")
                .createdAt(now)
                .updatedAt(now)
                .build();
        claimRepository.save(claim);

        Map<String, Object> ok = toMap(claim);
        ok.put("ok", true);
        ok.put("message", "Сумма отправлена арендатору. Подписать акт можно после его подтверждения.");
        return Optional.of(ok);
    }

    /**
     * Встречное предложение суммы (арендатор при open, арендодатель при countered).
     */
    @Transactional
    public Optional<Map<String, Object>> counterOffer(UUID claimId, UUID userId, Map<String, Object> body) {
        DepositPenaltyClaim claim = claimRepository.findById(claimId).orElse(null);
        if (claim == null) {
            return Optional.of(err("not_found", "Претензия не найдена."));
        }
        Deal d = dealRepository.findById(claim.getDealId()).orElse(null);
        if (d == null) {
            return Optional.of(err("not_found", "Сделка не найдена."));
        }
        BigDecimal amount = parseAmount(body != null ? body.get("amount_rub") : null);
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.of(err("invalid_amount", "Укажите сумму возмещения."));
        }
        BigDecimal deposit = nz(d.getEscrowDepositRub());
        if (amount.compareTo(deposit) > 0) {
            return Optional.of(err("amount_too_high", "Сумма не может превышать залог "
                    + deposit.toPlainString() + " ₽."));
        }
        String comment = str(body != null ? body.get("comment") : null);
        Instant now = Instant.now();

        if ("open".equals(claim.getStatus()) && userId.equals(claim.getRespondentUserId())) {
            // Арендатор предлагает свою сумму
            claim.setClaimedAmountRub(amount.setScale(2, RoundingMode.HALF_UP));
            claim.setOfferSide("tenant");
            claim.setOfferComment(comment.isBlank() ? null : comment);
            claim.setStatus("countered");
            claim.setUpdatedAt(now);
            claimRepository.save(claim);
            Map<String, Object> m = toMap(claim);
            m.put("ok", true);
            m.put("message", "Встречное предложение отправлено арендодателю.");
            return Optional.of(m);
        }
        if ("countered".equals(claim.getStatus()) && userId.equals(claim.getClaimantUserId())) {
            // Арендодатель отвечает новой суммой
            claim.setClaimedAmountRub(amount.setScale(2, RoundingMode.HALF_UP));
            claim.setOfferSide("landlord");
            claim.setOfferComment(comment.isBlank() ? null : comment);
            claim.setStatus("open");
            claim.setUpdatedAt(now);
            claimRepository.save(claim);
            Map<String, Object> m = toMap(claim);
            m.put("ok", true);
            m.put("message", "Новое предложение отправлено арендатору.");
            return Optional.of(m);
        }
        return Optional.of(err("forbidden", "Сейчас вы не можете предложить другую сумму."));
    }

    /**
     * Принять текущее предложение: арендатор при open, арендодатель при countered.
     */
    @Transactional
    public Optional<Map<String, Object>> acceptClaim(UUID claimId, UUID userId) {
        DepositPenaltyClaim claim = claimRepository.findById(claimId).orElse(null);
        if (claim == null) {
            return Optional.of(err("not_found", "Претензия не найдена."));
        }
        if ("open".equals(claim.getStatus()) && userId.equals(claim.getRespondentUserId())) {
            return markAccepted(claim, "Арендатор подтвердил частичный возврат залога");
        }
        if ("countered".equals(claim.getStatus()) && userId.equals(claim.getClaimantUserId())) {
            return markAccepted(claim, "Арендодатель принял встречное предложение арендатора");
        }
        return Optional.of(err("forbidden", "Сейчас вы не можете принять предложение."));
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
        if (!"open".equals(claim.getStatus()) && !"countered".equals(claim.getStatus())
                && !"disputed".equals(claim.getStatus())) {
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
        if (!asAdmin && !actorId.equals(claim.getRespondentUserId())
                && !actorId.equals(claim.getClaimantUserId())) {
            return Optional.of(err("forbidden", "Оспорить может участник сделки или админ."));
        }
        if (!"open".equals(claim.getStatus()) && !"countered".equals(claim.getStatus())
                && !"disputed".equals(claim.getStatus())) {
            return Optional.of(err("invalid_status", "Претензия уже обработана."));
        }
        Instant now = Instant.now();
        if (asAdmin) {
            claim.setStatus("rejected");
            claim.setResolvedBy(actorId);
            claim.setResolvedAt(now);
            claim.setResolutionComment(comment);
            claim.setApprovedAmountRub(BigDecimal.ZERO);
            Optional<String> refundErr = executeDepositSplit(d, BigDecimal.ZERO, claim.getId());
            if (refundErr.isPresent()) {
                return Optional.of(err("payout_error", refundErr.get()));
            }
            if ("dispute".equals(d.getStatus())) {
                d.setStatus(d.getStatusBeforeDispute() != null ? d.getStatusBeforeDispute() : "completed");
                d.setDisputeResolvedAt(now);
                d.setDisputeResolution("rejected");
                dealRepository.save(d);
            }
            claim.setUpdatedAt(now);
            claimRepository.save(claim);
            Map<String, Object> m = toMap(claim);
            m.put("ok", true);
            m.put("message", "Претензия отклонена, залог возвращён арендатору.");
            return Optional.of(m);
        }
        claim.setStatus("disputed");
        claim.setResolutionComment(comment != null && !comment.isBlank()
                ? comment
                : "Арендатор не согласен с частичным возвратом — нужна поддержка");
        claim.setUpdatedAt(now);
        claimRepository.save(claim);
        UUID chatId = summonDepositSupport(d, actorId, claim);
        Map<String, Object> m = toMap(claim);
        m.put("ok", true);
        m.put("message", "Мы подключили поддержку. Напишите в чат, почему не согласны с суммой.");
        if (chatId != null) {
            m.put("chat_id", chatId.toString());
        }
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

        Optional<String> splitErr = executeDepositSplit(d, penalty, claim.getId());
        if (splitErr.isPresent()) {
            return Optional.of(err("payout_error", splitErr.get()));
        }

        if (!RentalCardPaymentService.isPaygineRail(d.getPaymentRail())
                && (RentalCardPaymentService.RAIL_SBER_SAFE.equals(d.getPaymentRail())
                || sberClient.isConfigured() || sberClient.isStubMode())) {
            dealEscrowRepository.findByDealId(d.getId()).ifPresent(escrow -> {
                if (!"held".equals(escrow.getStatus())) {
                    return;
                }
                String sberBenId = beneficiaryService.sberBeneficiaryId(d.getTenantId()).orElse(null);
                sberClient.executePartial(
                        escrow.getExternalDealId() != null ? escrow.getExternalDealId() : d.getId().toString(),
                        sberBenId != null ? sberBenId : d.getTenantId().toString(),
                        penalty,
                        refund,
                        BigDecimal.ZERO,
                        beneficiaryService.sberPayerProfile(d.getLandlordId()).orElse(null));
            });
        }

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
        if (penalty.compareTo(BigDecimal.ZERO) > 0) {
            applyTenantDamageConsequences(d, resolverId, claim.getId(), comment);
            m.put("discipline_scale", UserDisciplineState.SCALE_RENTAL);
        }
        return Optional.of(m);
    }

    /**
     * Подтверждённое удержание из залога → страйк шкалы RENTAL (надёжность).
     * Вызывается только после успешного executeDepositSplit. Peer DealReview не трогаем.
     */
    private void applyTenantDamageConsequences(Deal d, UUID actorId, UUID claimId, String comment) {
        if (d == null || d.getTenantId() == null || d.getId() == null) {
            return;
        }
        String family = DisciplineService.familyKeyDepositDamage(d.getId());
        String idem = "deposit-damage:" + d.getId() + ":" + (claimId != null ? claimId : "none");
        disciplineService.recordConfirmedStrike(
                d.getTenantId(),
                UserDisciplineState.SCALE_RENTAL,
                UserDisciplineEvent.ROLE_TENANT,
                UserDisciplineEvent.REASON_DEPOSIT_DAMAGE_CONFIRMED,
                family,
                d.getId(),
                d.getRentalListingId(),
                actorId,
                comment != null ? comment : "Удержание из залога",
                idem);
    }

    /**
     * Согласие с суммой НЕ двигает деньги: удержание и возврат уходят только при
     * подписании акта возврата ({@link #settleDepositOnReturn}). Иначе арендодатель
     * может получить деньги и не подписать акт, важный при спорах.
     */
    private Optional<Map<String, Object>> markAccepted(DepositPenaltyClaim claim, String comment) {
        Deal d = dealRepository.findById(claim.getDealId()).orElse(null);
        if (d == null) {
            return Optional.of(err("not_found", "Сделка не найдена."));
        }
        Instant now = Instant.now();
        claim.setStatus("accepted");
        claim.setApprovedAmountRub(claim.getClaimedAmountRub());
        claim.setResolutionComment(comment);
        claim.setUpdatedAt(now);
        claimRepository.save(claim);
        Map<String, Object> m = toMap(claim);
        m.put("ok", true);
        m.put("penalty_rub", nz(claim.getApprovedAmountRub()).toPlainString());
        m.put("refund_rub", nz(d.getEscrowDepositRub()).subtract(nz(claim.getApprovedAmountRub()))
                .max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).toPlainString());
        m.put("payment_ok", true);
        m.put("message", "Сумма согласована. Деньги будут переведены после подписания акта возврата арендодателем.");
        return Optional.of(m);
    }

    @Transactional
    public Optional<Map<String, Object>> cancelUnsettled(UUID dealId, UUID landlordId) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !landlordId.equals(d.getLandlordId())) {
            return Optional.of(err("forbidden", "Отменить предложение может только арендодатель."));
        }
        List<DepositPenaltyClaim> open = claimRepository.findByDealIdOrderByCreatedAtDesc(dealId).stream()
                .filter(c -> OPEN_STATUSES.contains(c.getStatus()) && c.getResolvedAt() == null)
                .toList();
        if (claimRepository.findByDealIdOrderByCreatedAtDesc(dealId).stream()
                .anyMatch(c -> c.getResolvedAt() != null
                        && ("accepted".equals(c.getStatus()) || "resolved".equals(c.getStatus())))) {
            return Optional.of(err("already_paid",
                    "По залогу уже выполнен перевод. Полный возврат недоступен."));
        }
        Instant now = Instant.now();
        for (DepositPenaltyClaim c : open) {
            c.setStatus("cancelled");
            c.setUpdatedAt(now);
            claimRepository.save(c);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("cancelled", open.size());
        return Optional.of(m);
    }

    /**
     * Блок подписи акта возврата: нужен выбор full/partial; partial — только после подтверждения арендатора.
     */
    public Optional<String> blockReturnAct(Deal d, String depositReturnMode) {
        if (d == null) {
            return Optional.of("Сделка не найдена.");
        }
        BigDecimal dep = nz(d.getEscrowDepositRub());
        String method = d.getDepositMethod() != null ? d.getDepositMethod().trim().toLowerCase() : "platform";
        if (dep.compareTo(BigDecimal.ZERO) <= 0 || "cash".equals(method) || "none".equals(method)) {
            return Optional.empty();
        }
        String mode = depositReturnMode != null ? depositReturnMode.trim().toLowerCase() : "";
        if (!"full".equals(mode) && !"partial".equals(mode)) {
            return Optional.of("Выберите: вернуть залог полностью или частично.");
        }
        if ("partial".equals(mode)) {
            boolean agreed = claimRepository.findFirstByDealIdAndStatusInOrderByCreatedAtDesc(
                    d.getId(), List.of("accepted", "resolved")).isPresent();
            if (!agreed) {
                return Optional.of("Арендатор ещё не подтвердил частичный возврат залога.");
            }
            if (claimRepository.existsByDealIdAndStatusIn(d.getId(), List.of("open", "countered", "disputed"))) {
                return Optional.of("Частичный возврат ещё не согласован сторонами. Если не договорились — напишите в поддержку.");
            }
        }
        return Optional.empty();
    }

    /**
     * Деньги по залогу при подписании акта возврата. Не меняет статус сделки.
     */
    public Optional<String> settleDepositOnReturn(Deal d, String depositReturnMode) {
        if (d == null || d.getTenantId() == null) {
            return Optional.empty();
        }
        BigDecimal deposit = nz(d.getEscrowDepositRub());
        String method = d.getDepositMethod() != null ? d.getDepositMethod().trim().toLowerCase() : "platform";
        if (deposit.compareTo(BigDecimal.ZERO) <= 0 || "cash".equals(method) || "none".equals(method)) {
            return Optional.empty();
        }
        String mode = depositReturnMode != null ? depositReturnMode.trim().toLowerCase() : "full";
        BigDecimal penalty = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        DepositPenaltyClaim accepted = null;
        if ("partial".equals(mode)) {
            accepted = claimRepository.findFirstByDealIdAndStatusInOrderByCreatedAtDesc(
                    d.getId(), List.of("accepted", "resolved")).orElse(null);
            if (accepted == null) {
                return Optional.of("Арендатор ещё не подтвердил частичный возврат залога.");
            }
            penalty = (accepted.getApprovedAmountRub() != null
                    ? accepted.getApprovedAmountRub() : accepted.getClaimedAmountRub())
                    .max(BigDecimal.ZERO).min(deposit).setScale(2, RoundingMode.HALF_UP);
        } else {
            boolean fundsMoved = claimRepository.findByDealIdOrderByCreatedAtDesc(d.getId()).stream()
                    .anyMatch(c -> c.getResolvedAt() != null
                            && ("accepted".equals(c.getStatus()) || "resolved".equals(c.getStatus())));
            if (fundsMoved) {
                return Optional.of("По залогу уже выполнен перевод. Нельзя переключить на полный возврат.");
            }
            claimRepository.findByDealIdOrderByCreatedAtDesc(d.getId()).stream()
                    .filter(c -> OPEN_STATUSES.contains(c.getStatus()) && c.getResolvedAt() == null)
                    .forEach(c -> {
                        c.setStatus("cancelled");
                        c.setUpdatedAt(Instant.now());
                        claimRepository.save(c);
                    });
        }
        if (accepted != null && accepted.getResolvedAt() != null) {
            accepted.setStatus("resolved");
            accepted.setUpdatedAt(Instant.now());
            claimRepository.save(accepted);
            return Optional.empty();
        }
        Optional<String> splitErr = executeDepositSplit(d, penalty, accepted != null ? accepted.getId() : null);
        if (splitErr.isPresent()) {
            return splitErr;
        }
        if (accepted != null) {
            accepted.setStatus("resolved");
            accepted.setResolvedAt(Instant.now());
            accepted.setUpdatedAt(Instant.now());
            claimRepository.save(accepted);
        }
        if (penalty.compareTo(BigDecimal.ZERO) > 0) {
            applyTenantDamageConsequences(d, d.getLandlordId(),
                    accepted != null ? accepted.getId() : null,
                    "Частичный возврат залога при акте возврата");
        }
        return Optional.empty();
    }

    /**
     * Удержание арендодателю + остаток арендатору. Не завершает сделку.
     * unique_key Paygine: keep/back по претензии или dfull при полном возврате.
     */
    Optional<String> executeDepositSplit(Deal d, BigDecimal penalty, UUID claimId) {
        if (d == null || d.getTenantId() == null) {
            return Optional.of("Сделка не найдена.");
        }
        BigDecimal deposit = nz(d.getEscrowDepositRub());
        penalty = nz(penalty).max(BigDecimal.ZERO).min(deposit).setScale(2, RoundingMode.HALF_UP);
        BigDecimal refund = deposit.subtract(penalty).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        String keepKey = PaygineKubyshkaEscrowProvider.uniqueKey(claimId != null ? claimId : d.getId(), "keep");
        String backKey = claimId != null
                ? PaygineKubyshkaEscrowProvider.uniqueKey(claimId, "back")
                : PaygineKubyshkaEscrowProvider.uniqueKey(d.getId(), "dfull");

        if (RentalCardPaymentService.RAIL_CARD_HOLD.equals(d.getPaymentRail())) {
            if (penalty.compareTo(BigDecimal.ZERO) > 0) {
                if (!rentalCardPaymentService.captureDepositHold(d, penalty)) {
                    return Optional.of("Не удалось удержать сумму из залога на карте.");
                }
            } else if (!rentalCardPaymentService.releaseDepositHold(d)) {
                return Optional.of("Не удалось вернуть залог на карту.");
            }
            return Optional.empty();
        }

        if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
            boolean cardRail = !RentalCardPaymentService.isPaygineSbp(d.getPaymentRail());
            PaygineFeeMath.DepositSplitCost cost = PaygineFeeMath.depositSplitCost(deposit, penalty, cardRail);
            BigDecimal landlordRub = cost.landlordRub();
            BigDecimal tenantRub = cost.tenantRub();
            // SDPurchase до возврата залога — только если в копилке явно больше депозита
            // (fee ещё не списан). Если чеки уже были на p0 (133 / g0), capture вернёт true.
            if (d.isFirstPeriodPaidToLandlord()) {
                Optional<BigDecimal> liveBal = escrowPaymentService.livePiggyBalanceRub(d.getId());
                BigDecimal feeSlack = deposit.add(new BigDecimal("1.00"));
                if (liveBal.isPresent() && liveBal.get().compareTo(feeSlack) > 0) {
                    if (!escrowPaymentService.capturePayginePlatformFees(d)) {
                        // Не блокируем возврат залога из‑за повторного чека: деньги арендатора важнее.
                        // Ошибка уходит в отчёт; split продолжается.
                        String paygine = escrowPaymentService.lastPaygineError();
                        log.warn("Deal {} deposit split: platform fee capture failed ({}), continue refund",
                                d.getId(), paygine);
                        clientErrorReportService.reportPaymentFailure(
                                "deposit.split.fee",
                                "SDPurchase сервисного сбора не прошёл, возврат залога продолжен",
                                d.getTenantId(), d.getId(), paygine);
                    }
                }
            }
            // Комиссия за 2-й перевод — ДО выплат: после SDPayOut GetBalance часто busy.
            // Транзиент (туннель/cooldown) не блокируем keep/back: fee останется в копилки, суммы keep/tenant уже без fee.
            if (cost.feeRub().compareTo(BigDecimal.ZERO) > 0
                    && !escrowPaymentService.captureDepositTransferFee(d, cost.feeRub(), tenantRub)) {
                String paygine = escrowPaymentService.lastPaygineError();
                String low = paygine == null ? "" : paygine.toLowerCase();
                boolean transientPay = low.contains("недоступен") || low.contains("занят")
                        || low.contains("tunnel") || low.contains("cooldown") || low.contains("минут")
                        || low.contains("вовремя") || low.contains("timeout") || low.contains("timed out");
                boolean noMoney = low.contains("не хватает");
                if (noMoney && !transientPay) {
                    String msg = "Не удалось удержать комиссию банка за второй перевод залога.";
                    clientErrorReportService.reportPaymentFailure(
                            "deposit.split", msg, d.getTenantId(), d.getId(), paygine);
                    return Optional.of(msg);
                }
                log.warn("Deal {} deposit split: dsfee failed ({}), continue keep/back", d.getId(), paygine);
                clientErrorReportService.reportPaymentFailure(
                        "deposit.split.fee",
                        "Комиссия за второй перевод не списана, возврат залога продолжен",
                        d.getTenantId(), d.getId(), paygine);
            }
            if (landlordRub.compareTo(BigDecimal.ZERO) > 0
                    && !escrowPaymentService.payoutHeldNoCommission(d.getId(), d.getLandlordId(), landlordRub, keepKey)) {
                String paygine = escrowPaymentService.lastPaygineError();
                String low = paygine == null ? "" : paygine.toLowerCase();
                // Read timed out на SDPayOut: часто keep уже APPROVED — короткий повтор по тому же unique_key.
                boolean transientKeep = low.contains("недоступен") || low.contains("занят")
                        || low.contains("tunnel") || low.contains("cooldown") || low.contains("минут")
                        || low.contains("вовремя") || low.contains("timeout") || low.contains("timed out");
                if (transientKeep) {
                    try {
                        Thread.sleep(2500L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                    if (escrowPaymentService.payoutHeldNoCommission(
                            d.getId(), d.getLandlordId(), landlordRub, keepKey)) {
                        log.info("Deal {} deposit keep ok after transient retry", d.getId());
                    } else {
                        String msg = "Не удалось перечислить удержание из залога арендодателю.";
                        clientErrorReportService.reportPaymentFailure(
                                "deposit.split", msg, d.getLandlordId(), d.getId(),
                                escrowPaymentService.lastPaygineError());
                        return Optional.of(msg);
                    }
                } else {
                    String msg = "Не удалось перечислить удержание из залога арендодателю.";
                    clientErrorReportService.reportPaymentFailure(
                            "deposit.split", msg, d.getLandlordId(), d.getId(), paygine);
                    return Optional.of(msg);
                }
            }
            if (landlordRub.compareTo(BigDecimal.ZERO) > 0) {
                walletService.recordPaygineDepositWithhold(
                        d.getLandlordId(), d.getTenantId(), landlordRub, d.getId(), d.getRentalListingId());
            }
            String rail = tenantRub.compareTo(BigDecimal.ZERO) <= 0
                    ? null
                    : (cost.tenantViaSbp() ? "sbp" : (cardRail ? "card" : null));
            if (tenantRub.compareTo(BigDecimal.ZERO) > 0
                    && !escrowPaymentService.refundHeldEscrow(d.getId(), tenantRub, "Возврат залога", backKey, rail)) {
                String msg = "Не удалось вернуть остаток залога арендатору.";
                clientErrorReportService.reportPaymentFailure(
                        "deposit.split", msg, d.getTenantId(), d.getId(),
                        escrowPaymentService.lastPaygineError());
                return Optional.of(msg);
            }
            if (tenantRub.compareTo(BigDecimal.ZERO) > 0) {
                walletService.recordPaygineDepositRefundToTenant(
                        d.getTenantId(), tenantRub, d.getId(), d.getRentalListingId());
            }
            if (claimId != null) {
                Optional<DepositPenaltyClaim> row = claimRepository.findById(claimId);
                if (row != null) {
                    row.ifPresent(c -> {
                        c.setTransferFeeRub(cost.feeRub());
                        c.setUpdatedAt(Instant.now());
                        claimRepository.save(c);
                    });
                }
            }
            return Optional.empty();
        }

        // Legacy Wallet-split отключён: без Paygine/card-hold денег не двигаем.
        return Optional.of("Залог не на Paygine/card-hold: операционный Wallet отключён. Нужна сверка.");
    }

    /**
     * Итог по залогу для истории сделки и админки: сколько удержали, сколько вернули.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> depositOutcome(Deal d) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (d == null) {
            m.put("outcome", "none");
            m.put("deposit_rub", "0.00");
            m.put("withheld_rub", "0.00");
            m.put("refunded_rub", "0.00");
            m.put("claims", List.of());
            return m;
        }
        BigDecimal deposit = nz(d.getEscrowDepositRub()).setScale(2, RoundingMode.HALF_UP);
        List<DepositPenaltyClaim> claims = d.getId() == null
                ? List.of()
                : claimRepository.findByDealIdOrderByCreatedAtDesc(d.getId());
        boolean open = claims.stream()
                .anyMatch(c -> OPEN_STATUSES.contains(c.getStatus()) && c.getResolvedAt() == null);
        BigDecimal withheld = BigDecimal.ZERO;
        Instant settledAt = null;
        for (DepositPenaltyClaim c : claims) {
            if (c.getResolvedAt() == null) {
                continue;
            }
            String st = c.getStatus();
            if (!"accepted".equals(st) && !"resolved".equals(st) && !"rejected".equals(st)) {
                continue;
            }
            BigDecimal part = "rejected".equals(st)
                    ? BigDecimal.ZERO
                    : (c.getApprovedAmountRub() != null ? c.getApprovedAmountRub() : c.getClaimedAmountRub());
            withheld = withheld.add(nz(part));
            if (settledAt == null || c.getResolvedAt().isAfter(settledAt)) {
                settledAt = c.getResolvedAt();
            }
        }
        withheld = withheld.max(BigDecimal.ZERO).min(deposit).setScale(2, RoundingMode.HALF_UP);
        String outcome;
        if (open) {
            outcome = "pending";
        } else if (settledAt == null) {
            boolean closed = "completed".equals(d.getStatus()) || d.getCompletedAt() != null
                    || "cancelled".equals(d.getStatus());
            outcome = closed ? "full_return" : "none";
            if ("full_return".equals(outcome)) {
                withheld = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            }
        } else if (withheld.compareTo(BigDecimal.ZERO) == 0) {
            outcome = "full_return";
        } else if (withheld.compareTo(deposit) >= 0) {
            outcome = "full_keep";
        } else {
            outcome = "partial_return";
        }
        BigDecimal transferFee = claims.stream()
                .filter(c -> c.getResolvedAt() != null)
                .map(c -> nz(c.getTransferFeeRub()))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal refunded = "none".equals(outcome) || "pending".equals(outcome)
                ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : deposit.subtract(withheld).subtract(transferFee).max(BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP);
        if ("pending".equals(outcome)) {
            withheld = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        m.put("deposit_rub", deposit.toPlainString());
        m.put("withheld_rub", withheld.toPlainString());
        m.put("refunded_rub", refunded.toPlainString());
        m.put("transfer_fee_rub", transferFee.toPlainString());
        m.put("outcome", outcome);
        if (settledAt != null) {
            m.put("settled_at", settledAt.toString());
        }
        m.put("claims", claims.stream().map(this::toMap).toList());
        return m;
    }

    /** Есть согласованная/открытая претензия без перевода — остаток залога трогать нельзя. */
    @Transactional(readOnly = true)
    public boolean hasUnsettledClaim(UUID dealId) {
        return claimRepository.findByDealIdOrderByCreatedAtDesc(dealId).stream()
                .anyMatch(c -> c.getResolvedAt() == null && OPEN_STATUSES.contains(c.getStatus()));
    }

    private UUID summonDepositSupport(Deal d, UUID userId, DepositPenaltyClaim claim) {
        if (d == null || userId == null || claim == null) {
            return null;
        }
        UUID chatId = d.getChatId();
        if (chatId == null && d.getRentalListingId() != null) {
            chatId = chatService.getOrCreateChat(userId, d.getRentalListingId(), null, null)
                    .map(DealChat::getId)
                    .orElse(null);
            if (chatId != null) {
                d.setChatId(chatId);
                dealRepository.save(d);
            }
        }
        if (chatId == null) {
            return null;
        }
        BigDecimal deposit = nz(d.getEscrowDepositRub());
        BigDecimal keep = nz(claim.getApprovedAmountRub() != null
                ? claim.getApprovedAmountRub() : claim.getClaimedAmountRub());
        boolean cardRail = RentalCardPaymentService.isPaygineRail(d.getPaymentRail())
                && !RentalCardPaymentService.isPaygineSbp(d.getPaymentRail());
        PaygineFeeMath.DepositSplitCost cost = PaygineFeeMath.depositSplitCost(deposit, keep, cardRail);
        BigDecimal refund = cost.tenantRub();
        String listing = d.getRentalListingId() != null
                ? rentalListingRepository.findById(d.getRentalListingId()).map(RentalListing::getTitle).orElse("аренда")
                : "аренда";
        if (listing.length() > 60) {
            listing = listing.substring(0, 60) + "…";
        }
        String title = "Спор по залогу «" + listing + "»: удержать " + keep.toPlainString()
                + " ₽, вернуть " + refund.toPlainString() + " ₽";
        chatService.summonSupport(userId, chatId, d.getId(),
                SupportIncident.TYPE_DEPOSIT_CLAIM, title, claim.getId(), keep);
        return chatId;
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
        if (c.getTransferFeeRub() != null) {
            m.put("transfer_fee_rub", c.getTransferFeeRub().toPlainString());
        }
        m.put("reason", c.getReason());
        m.put("offer_side", c.getOfferSide() != null ? c.getOfferSide() : "landlord");
        m.put("offer_comment", c.getOfferComment());
        m.put("evidence_urls", c.getEvidenceUrls() != null ? c.getEvidenceUrls() : List.of());
        m.put("awaiting", "open".equals(c.getStatus()) ? "tenant"
                : ("countered".equals(c.getStatus()) ? "landlord"
                : ("disputed".equals(c.getStatus()) ? "support" : null)));
        m.put("funds_settled", c.getResolvedAt() != null
                && ("accepted".equals(c.getStatus()) || "resolved".equals(c.getStatus())));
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
