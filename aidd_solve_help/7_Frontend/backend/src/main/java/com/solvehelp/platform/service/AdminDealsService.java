package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.SupportIncident;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.payment.PaygineKubyshkaEscrowProvider;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.SupportIncidentRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.web.admin.AdminDealMapper;
import com.solvehelp.platform.web.user.UserDisplayName;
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
    private final RentalListingRepository rentalListingRepository;
    private final WalletService walletService;
    private final DealsService dealsService;
    private final AdminAuditService adminAuditService;
    private final NotificationService notificationService;
    private final DepositPenaltyService depositPenaltyService;
    private final EscrowPaymentService escrowPaymentService;
    private final RentalRenewalService rentalRenewalService;
    private final PlatformFinanceProperties financeProperties;
    private final UserRepository userRepository;
    private final CardPaymentsService cardPaymentsService;
    private final SupportIncidentRepository supportIncidentRepository;

    public static final String ERR_PAYGINE_TASK_WALLET_FORBIDDEN = "paygine_task_wallet_forbidden";
    public static final String ERR_LEGACY_WALLET_RETIRED = "legacy_wallet_retired";

    private static final String MSG_PAYGINE_TASK_WALLET_FORBIDDEN =
            "Paygine-сделка задания: legacy Wallet (unfreeze/payExecutor) запрещён при открытом "
                    + "escrow/piggy или money_status pending/blocked_hold_state. "
                    + "Требуется финансовая сверка с холдом. Статус сделки и dispute не изменены. "
                    + "Новый Paygine-закрывающий механизм здесь не запускается.";

    private static final String MSG_LEGACY_WALLET_RETIRED =
            "Операционный legacy Wallet отключён. Деньги TASK/RENTAL только через Paygine Кубышку. "
                    + "Статус сделки не изменён; новый обходной механизм не запускается.";

    public Map<String, Object> list(String status, String dealType, int page, int size) {
        return list(status, dealType, null, page, size);
    }

    public Map<String, Object> list(String status, String dealType, String query, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        String st = status != null ? status.trim() : "";
        String dt = dealType != null ? dealType.trim() : "";
        String q = query != null ? query.trim() : "";
        UUID exactId = parseUuid(q);
        Page<Deal> result = q.isEmpty()
                ? dealRepository.findAdminFiltered(
                        st.isEmpty() ? null : st,
                        dt.isEmpty() ? null : dt,
                        PageRequest.of(p, s))
                : dealRepository.findAdminFilteredSearch(
                st.isEmpty() ? null : st,
                dt.isEmpty() ? null : dt,
                        q,
                        exactId,
                PageRequest.of(p, s));
        List<Deal> deals = result.getContent();
        Map<UUID, String> listingTitles = listingTitlesFor(deals);
        Map<UUID, User> users = usersFor(deals);
        List<Map<String, Object>> items = deals.stream()
                .map(d -> enrichSummary(d, listingTitles, users))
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
        return dealRepository.findById(dealId).map(d -> {
            Map<String, Object> m = AdminDealMapper.toDetail(d);
            Map<UUID, String> titles = listingTitlesFor(List.of(d));
            Map<UUID, User> users = usersFor(List.of(d));
            m.putAll(partyFields(d, users));
            m.put("listing_title", titles.getOrDefault(listingKey(d), ""));
            m.put("deposit_claims", depositPenaltyService.listForAdmin(dealId));
            m.putAll(depositPenaltyService.depositOutcome(d));
            m.putAll(moneySnapshot(d));
            m.putAll(boundCardFields(d));
            return m;
        });
    }

    /** Last4 привязанных карт — куда уйдёт выплата хосту и возврат залога арендатору. */
    private Map<String, Object> boundCardFields(Deal d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("landlord_card_last4", boundCardLast4(d.getLandlordId()));
        m.put("tenant_card_last4", boundCardLast4(d.getTenantId()));
        m.put("customer_card_last4", boundCardLast4(d.getCustomerId()));
        m.put("executor_card_last4", boundCardLast4(d.getExecutorId()));
        return m;
    }

    private String boundCardLast4(UUID userId) {
        if (userId == null || cardPaymentsService == null) {
            return "";
        }
        return cardPaymentsService.resolvePayginePayoutDest(userId)
                .map(CardPaymentsService.PayginePayoutDest::last4)
                .filter(s -> s != null && !s.isBlank())
                .orElseGet(() -> {
                    Map<String, Object> primary = cardPaymentsService.primaryCard(userId);
                    Object last4 = primary != null ? primary.get("last4") : null;
                    return last4 != null ? last4.toString() : "";
                });
    }

    private Map<String, Object> enrichSummary(Deal d, Map<UUID, String> listingTitles, Map<UUID, User> users) {
        Map<String, Object> m = AdminDealMapper.toSummary(d);
        m.put("listing_title", listingTitles.getOrDefault(listingKey(d), ""));
        m.putAll(partyFields(d, users));
        Map<String, Object> deposit = depositPenaltyService.depositOutcome(d);
        m.put("deposit_outcome", deposit.get("outcome"));
        m.put("deposit_withheld_rub", deposit.get("withheld_rub"));
        m.put("deposit_refunded_rub", deposit.get("refunded_rub"));
        m.put("escrow_deposit_rub", d.getEscrowDepositRub() != null ? d.getEscrowDepositRub().toPlainString() : "0");
        return m;
    }

    private Map<String, Object> partyFields(Deal d, Map<UUID, User> users) {
        Map<String, Object> m = new HashMap<>();
        putParty(m, "tenant", d.getTenantId(), users);
        putParty(m, "landlord", d.getLandlordId(), users);
        putParty(m, "customer", d.getCustomerId(), users);
        putParty(m, "executor", d.getExecutorId(), users);
        return m;
    }

    private static void putParty(Map<String, Object> m, String role, UUID userId, Map<UUID, User> users) {
        if (userId == null) {
            m.put(role + "_name", "");
            m.put(role + "_phone", "");
            return;
        }
        User u = users.get(userId);
        m.put(role + "_name", UserDisplayName.from(u));
        m.put(role + "_phone", u != null && u.getPhone() != null ? u.getPhone() : "");
    }

    private static UUID listingKey(Deal d) {
        return d.getRentalListingId() != null ? d.getRentalListingId() : d.getTaskListingId();
    }

    private Map<UUID, String> listingTitlesFor(List<Deal> deals) {
        Set<UUID> rentalIds = new HashSet<>();
        Set<UUID> taskIds = new HashSet<>();
        for (Deal d : deals) {
            if (d.getRentalListingId() != null) {
                rentalIds.add(d.getRentalListingId());
            }
            if (d.getTaskListingId() != null) {
                taskIds.add(d.getTaskListingId());
            }
        }
        Map<UUID, String> titles = new HashMap<>();
        if (!rentalIds.isEmpty()) {
            for (RentalListing r : rentalListingRepository.findAllById(rentalIds)) {
                titles.put(r.getId(), r.getTitle() != null ? r.getTitle() : "");
            }
        }
        if (!taskIds.isEmpty()) {
            for (TaskListing t : taskListingRepository.findAllById(taskIds)) {
                String desc = t.getDescription() != null ? t.getDescription().trim() : "";
                titles.put(t.getId(), desc.length() > 80 ? desc.substring(0, 80) + "…" : desc);
            }
        }
        return titles;
    }

    private Map<UUID, User> usersFor(List<Deal> deals) {
        Set<UUID> ids = new HashSet<>();
        for (Deal d : deals) {
            if (d.getTenantId() != null) ids.add(d.getTenantId());
            if (d.getLandlordId() != null) ids.add(d.getLandlordId());
            if (d.getCustomerId() != null) ids.add(d.getCustomerId());
            if (d.getExecutorId() != null) ids.add(d.getExecutorId());
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, User> users = new HashMap<>();
        for (User u : userRepository.findAllById(ids)) {
            users.put(u.getId(), u);
        }
        return users;
    }

    private static UUID parseUuid(String q) {
        if (q == null || q.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(q.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    Map<String, Object> moneySnapshot(Deal d) {
        Map<String, Object> m = new LinkedHashMap<>();
        BigDecimal period = periodAmount(d);
        BigDecimal reserved = RentalRenewalService.reservedInPiggy(d);
        Optional<BigDecimal> live = escrowPaymentService.livePiggyBalanceRub(d.getId());
        BigDecimal ledger = nz(escrowPaymentService.escrowRemainingRub(d.getId()));
        BigDecimal piggy = live.filter(v -> v.compareTo(BigDecimal.ZERO) > 0).orElse(ledger);
        BigDecimal available = piggy.subtract(reserved).max(BigDecimal.ZERO);
        m.put("piggy_live_rub", live.map(v -> v.setScale(2, RoundingMode.HALF_UP).toPlainString()).orElse(null));
        m.put("escrow_remaining_rub", ledger.setScale(2, RoundingMode.HALF_UP).toPlainString());
        m.put("reserved_deposit_rub", reserved.toPlainString());
        m.put("rent_available_rub", available.setScale(2, RoundingMode.HALF_UP).toPlainString());
        m.put("period_due_rub", d.isFirstPeriodPaidToLandlord() ? "0.00" : period.toPlainString());
        m.put("delivery_due_rub", d.isDeliveryFeePaidToLandlord() ? "0.00" : nz(d.getDeliveryFeeRub())
                .setScale(2, RoundingMode.HALF_UP).toPlainString());
        m.put("acts_signed", RentalRenewalService.bothHandoverActsSigned(d));
        m.put("rental_period_mode", d.getRentalPeriodMode() != null ? d.getRentalPeriodMode() : "daily");
        m.put("rental_next_charge_at", d.getRentalNextChargeAt() != null ? d.getRentalNextChargeAt().toString() : "");
        String err = escrowPaymentService.lastPaygineError();
        m.put("last_paygine_error", err != null ? err : "");
        return m;
    }

    /**
     * Приоритетная выплата поддержки: обходит backoff и акты.
     * target: landlord_period | landlord_delivery | landlord_due | tenant_leftover | tenant_full
     * tenant_full — весь живой остаток Кубышки (включая залог); высший приоритет админки.
     */
    @Transactional
    public Map<String, Object> forcePayout(UUID adminId, UUID dealId, String target, String reason) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (reason == null || reason.trim().isEmpty()) {
            out.put("ok", false);
            out.put("error", "reason_required");
            out.put("message", "Укажите причину — без неё приоритетная выплата недоступна.");
            return out;
        }
        String tgt = target != null ? target.trim().toLowerCase() : "";
        if (!List.of("landlord_period", "landlord_delivery", "landlord_due",
                "tenant_leftover", "tenant_full").contains(tgt)) {
            out.put("ok", false);
            out.put("error", "unknown_target");
            out.put("message", "Неизвестный тип выплаты.");
            return out;
        }
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !"rental".equals(d.getDealType())) {
            out.put("ok", false);
            out.put("error", "not_rental");
            out.put("message", "Принудительная выплата доступна только для аренды.");
            return out;
        }
        if ("cancelled".equals(d.getStatus()) && !"tenant_full".equals(tgt)) {
            out.put("ok", false);
            out.put("error", "cancelled");
            out.put("message", "Сделка отменена — выплаты недоступны.");
            return out;
        }
        String why = reason.trim();
        boolean ok;
        BigDecimal moved = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if ("tenant_full".equals(tgt)) {
            escrowPaymentService.preparePaygineSplit(d.getId(), true);
            Optional<BigDecimal> live = escrowPaymentService.livePiggyBalanceRub(d.getId());
            moved = live.filter(v -> v.compareTo(BigDecimal.ZERO) > 0)
                    .orElse(nz(escrowPaymentService.escrowRemainingRub(d.getId())))
                    .setScale(2, RoundingMode.HALF_UP);
            ok = escrowPaymentService.refundFullPiggyToTenantPriority(
                    d.getId(), "Поддержка: полный возврат Кубышки — " + why);
            if (ok && moved.compareTo(BigDecimal.ZERO) > 0) {
                d.setDepositHoldStatus("refunded");
                dealRepository.save(d);
            }
        } else if ("tenant_leftover".equals(tgt)) {
            BigDecimal leftover = tenantLeftoverAmount(d);
            ok = payoutTenantLeftover(d, leftover, why);
            if (ok) {
                moved = leftover;
            }
        } else {
            PayoutMoved r = payoutLandlordTarget(d, tgt, why);
            ok = r.ok();
            moved = r.moved();
            d = dealRepository.findById(dealId).orElse(d);
        }
        out.put("ok", ok);
        out.put("target", tgt);
        out.put("amount_rub", moved.toPlainString());
        out.putAll(moneySnapshot(dealRepository.findById(dealId).orElse(d)));
        if (ok) {
            out.put("message", switch (tgt) {
                case "landlord_delivery" -> "Доставка перечислена арендодателю.";
                case "tenant_leftover" -> "Остаток аренды (без залога) возвращён арендатору.";
                case "tenant_full" -> "Весь остаток Кубышки (включая залог) возвращён арендатору.";
                default -> "Выплата арендодателю выполнена. Залог в резерве не тронут.";
            });
            adminAuditService.log(adminId, "force_payout_" + tgt, dealId,
                    "tenant_full".equals(tgt) || "tenant_leftover".equals(tgt) ? d.getTenantId() : d.getLandlordId(),
                    moved, why, null);
        } else {
            String paygine = escrowPaymentService.lastPaygineError();
            out.put("error", "payout_failed");
            out.put("paygine_error", paygine != null ? paygine : "");
            out.put("message", paygine != null && !paygine.isBlank()
                    ? "Не удалось выплатить: " + paygine
                    : "Не удалось выплатить. Проверьте карту получателя, туннель B2P и остаток Кубышки.");
        }
        return out;
    }

    private record PayoutMoved(boolean ok, BigDecimal moved) {}

    private PayoutMoved payoutLandlordTarget(Deal d, String target, String reason) {
        BigDecimal moved = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        boolean needPeriod = ("landlord_period".equals(target) || "landlord_due".equals(target))
                && !d.isFirstPeriodPaidToLandlord();
        boolean needDelivery = ("landlord_delivery".equals(target) || "landlord_due".equals(target))
                && !d.isDeliveryFeePaidToLandlord() && nz(d.getDeliveryFeeRub()).compareTo(BigDecimal.ZERO) > 0;
        if (!needPeriod && !needDelivery) {
            return new PayoutMoved(true, moved);
        }
        if (needPeriod) {
            if (!payoutLandlordPeriod(d, reason)) {
                return new PayoutMoved(false, moved);
            }
            moved = moved.add(periodAmount(d));
            d = dealRepository.findById(d.getId()).orElse(d);
        }
        if (needDelivery) {
            BigDecimal del = nz(d.getDeliveryFeeRub()).setScale(2, RoundingMode.HALF_UP);
            if (!payoutLandlordDelivery(d, del, reason)) {
                return new PayoutMoved(false, moved);
            }
            moved = moved.add(del);
        }
        return new PayoutMoved(true, moved);
    }

    private boolean payoutLandlordPeriod(Deal d, String reason) {
        if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())
                || RentalCardPaymentService.RAIL_CARD_HOLD.equals(d.getPaymentRail())
                || escrowPaymentService.isEscrowHeld(d.getId())) {
            return rentalRenewalService.forceChargePeriod(d.getId());
        }
        BigDecimal amount = periodAmount(d);
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            d.setFirstPeriodPaidToLandlord(true);
            dealRepository.save(d);
            return true;
        }
        boolean ok = walletService.payLandlordFromRentalFrozenSplit(
                d.getTenantId(), d.getLandlordId(), amount, BigDecimal.ZERO,
                d.getId(), d.getRentalListingId(), "Поддержка: " + reason);
        if (ok) {
            d.setFirstPeriodPaidToLandlord(true);
            dealRepository.save(d);
        }
        return ok;
    }

    private boolean payoutLandlordDelivery(Deal d, BigDecimal del, String reason) {
        boolean ok;
        if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
            ok = escrowPaymentService.settleHeldEscrowPriority(d.getId(), d.getLandlordId(), del, "del");
        } else if (escrowPaymentService.isEscrowHeld(d.getId())) {
            ok = escrowPaymentService.settleHeldEscrow(d.getId(), d.getLandlordId(), del, "del");
        } else {
            ok = walletService.payLandlordFromRentalFrozenSplit(
                    d.getTenantId(), d.getLandlordId(), BigDecimal.ZERO, del,
                    d.getId(), d.getRentalListingId(), "Поддержка: доставка — " + reason);
        }
        if (ok) {
            d.setDeliveryFeePaidToLandlord(true);
            dealRepository.save(d);
        }
        return ok;
    }

    private BigDecimal tenantLeftoverAmount(Deal d) {
        return nz(escrowPaymentService.paygineTenantRefundableRub(d));
    }

    private boolean payoutTenantLeftover(Deal d, BigDecimal leftover, String reason) {
        if (leftover.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
            return escrowPaymentService.refundHeldEscrowPriority(
                    d.getId(), leftover, "Поддержка: остаток аренды — " + reason,
                    PaygineKubyshkaEscrowProvider.uniqueKey(d.getId(), "st"));
        }
        if (d.getTenantId() == null) {
            return false;
        }
        return walletService.releaseRentalEscrowFullRefundToTenant(
                d.getTenantId(), leftover, d.getId(), d.getRentalListingId(),
                "Поддержка: остаток аренды — " + reason);
    }

    private BigDecimal periodAmount(Deal d) {
        if (d.getRentalListingId() == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        RentalListing listing = rentalListingRepository.findById(d.getRentalListingId()).orElse(null);
        if (listing == null) {
            return nz(d.getEscrowFirstPeriodRub()).setScale(2, RoundingMode.HALF_UP);
        }
        return RentalRenewalService.periodSpec(d, listing).amount();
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

    /**
     * Админ-отмена. На Paygine деньги двигаются реально; при сбое возврата сделка НЕ закрывается.
     */
    @Transactional
    public Map<String, Object> adminCancel(UUID adminId, UUID dealId, String refund, String reason) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (reason == null || reason.trim().isEmpty()) {
            out.put("ok", false);
            out.put("error", "reason_required");
            out.put("message", "Укажите причину.");
            return out;
        }
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || "cancelled".equals(d.getStatus()) || "completed".equals(d.getStatus())) {
            out.put("ok", false);
            out.put("error", "bad_status");
            out.put("message", "Сделка не найдена или уже закрыта.");
            return out;
        }
        String refundMode = refund != null ? refund.trim().toLowerCase() : "full";
        BigDecimal amountMoved = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        if ("rental".equals(d.getDealType())) {
            if (!"none".equals(refundMode)) {
                escrowPaymentService.preparePaygineSplit(d.getId(), true);
                boolean paygine = RentalCardPaymentService.isPaygineRail(d.getPaymentRail());
                if (paygine) {
                    boolean refundOk;
                    if ("deposit_only".equals(refundMode)) {
                        BigDecimal deposit = nz(d.getEscrowDepositRub());
                        refundOk = deposit.compareTo(BigDecimal.ZERO) <= 0
                                || escrowPaymentService.refundHeldEscrowPriority(
                                d.getId(), deposit, "Админ: возврат залога — " + reason,
                                PaygineKubyshkaEscrowProvider.uniqueKey(d.getId(), "ade"));
                        amountMoved = deposit;
                    } else {
                        Optional<BigDecimal> live = escrowPaymentService.livePiggyBalanceRub(d.getId());
                        BigDecimal toRefund = live.filter(v -> v.compareTo(BigDecimal.ZERO) > 0)
                                .orElse(rentalFrozenRemaining(d));
                        // При полной отмене сборы площадки не возвращаем, если ещё не списаны с копилки.
                        BigDecimal keep = escrowPaymentService.platformKeepOnCancelRub(d);
                        toRefund = toRefund.subtract(keep).max(BigDecimal.ZERO)
                                .setScale(2, RoundingMode.HALF_UP);
                        refundOk = toRefund.compareTo(BigDecimal.ZERO) <= 0
                                || escrowPaymentService.refundHeldEscrowPriority(
                                d.getId(), toRefund, "Админ: полный возврат — " + reason,
                                PaygineKubyshkaEscrowProvider.uniqueKey(d.getId(), "adc"));
                        amountMoved = toRefund;
                    }
                    if (!refundOk) {
                        String paygineErr = escrowPaymentService.lastPaygineError();
                        out.put("ok", false);
                        out.put("error", "refund_failed");
                        out.put("paygine_error", paygineErr != null ? paygineErr : "");
                        out.put("message", paygineErr != null && !paygineErr.isBlank()
                                ? "Возврат не прошёл, сделка не отменена: " + paygineErr
                                : "Возврат не прошёл (туннель/карта). Сделка не отменена.");
                        out.putAll(moneySnapshot(d));
                        return out;
                    }
                } else {
                    out.put("ok", false);
                    out.put("error", ERR_LEGACY_WALLET_RETIRED);
                    out.put("message", MSG_LEGACY_WALLET_RETIRED);
                    out.put("deal_status", d.getStatus());
                    return out;
                }
            }
        } else if ("task".equals(d.getDealType()) && d.getCustomerId() != null && d.getTaskListingId() != null) {
            if (!"none".equals(refundMode)) {
                if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
                    // Существующий settle Кубышки (не Wallet): полный возврат с удержанием сборов при штрафе.
                    d.setTaskCancelPenaltyRub(nz(d.getTaskCancelPenaltyRub()));
                    dealRepository.save(d);
                    escrowPaymentService.settlePaygineCancelKeepFeesAndRefund(d.getId());
                } else {
                    out.put("ok", false);
                    out.put("error", ERR_LEGACY_WALLET_RETIRED);
                    out.put("message", MSG_LEGACY_WALLET_RETIRED);
                    out.put("deal_status", d.getStatus());
                    return out;
                }
            }
        }

        d.setStatus("cancelled");
        d.setCompletedAt(Instant.now());
        Deal saved = dealRepository.save(d);
        adminAuditService.log(adminId, "deal_cancel_" + refundMode, dealId, null, amountMoved, reason, null);
        out.put("ok", true);
        out.put("message", "Сделка отменена" + (amountMoved.compareTo(BigDecimal.ZERO) > 0
                ? (", возврат " + amountMoved.toPlainString() + " ₽") : ""));
        out.put("amount_rub", amountMoved.toPlainString());
        out.put("deal", AdminDealMapper.toDetail(saved));
        return out;
    }

    /**
     * Принудительное завершение. Админка всегда закрывает статус.
     * Деньги — best-effort: сбои Paygine пишем в {@code warnings}, сделку не блокируем.
     */
    @Transactional
    public Map<String, Object> adminComplete(UUID adminId, UUID dealId, String reason) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (reason == null || reason.trim().isEmpty()) {
            out.put("ok", false);
            out.put("error", "reason_required");
            out.put("message", "Укажите причину.");
            return out;
        }
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || "cancelled".equals(d.getStatus()) || "completed".equals(d.getStatus())) {
            out.put("ok", false);
            out.put("error", "bad_status");
            out.put("message", "Сделка не найдена или уже закрыта.");
            return out;
        }
        List<String> warnings = new ArrayList<>();
        if ("task".equals(d.getDealType()) && d.getCustomerId() != null) {
            if (d.getExecutorId() == null) {
                out.put("ok", false);
                out.put("error", "no_executor");
                out.put("message", "У задания нет исполнителя — завершить с выплатой нельзя.");
                return out;
            }
            if (!"pending_payment".equals(d.getStatus())) {
                d.setStatus("pending_payment");
                dealRepository.save(d);
            }
            DealsService.TaskDealCompletionResult r = dealsService.completeTaskDeal(dealId, d.getCustomerId());
            if (r != DealsService.TaskDealCompletionResult.SUCCESS) {
                String paygineErr = escrowPaymentService.lastPaygineError();
                String moneyNote = r == DealsService.TaskDealCompletionResult.INSUFFICIENT_FUNDS
                        ? (paygineErr != null && !paygineErr.isBlank()
                        ? "Выплата исполнителю не прошла: " + paygineErr
                        : "Недостаточно средств на эскроу/балансе для выплаты исполнителю.")
                        : "Штатное завершение задачи не прошло — статус закрыт принудительно.";
                warnings.add(moneyNote);
                Deal force = dealRepository.findById(dealId).orElse(d);
                force.setStatus("completed");
                force.setCompletedAt(Instant.now());
                Deal saved = dealRepository.save(force);
                adminAuditService.log(adminId, "deal_complete_forced", dealId, d.getCustomerId(), null, reason, null);
                out.put("ok", true);
                out.put("forced", true);
                out.put("warnings", warnings);
                out.put("paygine_error", paygineErr != null ? paygineErr : "");
                out.put("message", "Сделка завершена принудительно. Внимание: " + moneyNote);
                out.put("deal", AdminDealMapper.toDetail(saved));
                return out;
            }
            Deal saved = dealRepository.findById(dealId).orElse(d);
            adminAuditService.log(adminId, "deal_complete", dealId, d.getCustomerId(), null, reason, null);
            out.put("ok", true);
            out.put("message", "Сделка завершена.");
            out.put("deal", AdminDealMapper.toDetail(saved));
            return out;
        }
        if (!"rental".equals(d.getDealType())) {
            out.put("ok", false);
            out.put("error", "unsupported");
            out.put("message", "Неизвестный тип сделки.");
            return out;
        }
        BigDecimal paidOut = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (d.getTenantId() != null && d.getLandlordId() != null) {
            boolean due = !d.isFirstPeriodPaidToLandlord()
                    || (!d.isDeliveryFeePaidToLandlord() && nz(d.getDeliveryFeeRub()).compareTo(BigDecimal.ZERO) > 0);
            if (due) {
                PayoutMoved r = payoutLandlordTarget(d, "landlord_due", reason);
                if (!r.ok()) {
                    String paygineErr = escrowPaymentService.lastPaygineError();
                    warnings.add(paygineErr != null && !paygineErr.isBlank()
                            ? "Выплата арендодателю не прошла: " + paygineErr
                            : "Выплата арендодателю не прошла — деньги могли остаться в Кубышке.");
                    if (paygineErr != null && !paygineErr.isBlank()) {
                        out.put("paygine_error", paygineErr);
                    }
                } else {
                    paidOut = r.moved();
                }
                d = dealRepository.findById(dealId).orElse(d);
            }
            if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
                if (!escrowPaymentService.capturePayginePlatformFees(d)) {
                    String paygineErr = escrowPaymentService.lastPaygineError();
                    warnings.add(paygineErr != null && !paygineErr.isBlank()
                            ? "Списание комиссии Nadoo не прошло: " + paygineErr
                            : "Списание комиссии Nadoo не прошло.");
                    if (paygineErr != null && !paygineErr.isBlank()) {
                        out.put("paygine_error", paygineErr);
                    }
                }
                Optional<BigDecimal> live = escrowPaymentService.livePiggyBalanceRub(d.getId());
                BigDecimal leftover = live.filter(v -> v.compareTo(BigDecimal.ZERO) > 0)
                        .orElse(nz(escrowPaymentService.escrowRemainingRub(d.getId())));
                leftover = leftover.subtract(nz(escrowPaymentService.platformFeesDueRub(d)))
                        .max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
                if (leftover.compareTo(BigDecimal.ZERO) > 0) {
                    boolean refundOk = escrowPaymentService.refundHeldEscrowPriority(
                            d.getId(), leftover, "Админ: возврат остатка Кубышки при завершении — " + reason,
                            PaygineKubyshkaEscrowProvider.uniqueKey(d.getId(), "adc"));
                    if (!refundOk) {
                        String paygineErr = escrowPaymentService.lastPaygineError();
                        warnings.add(paygineErr != null && !paygineErr.isBlank()
                                ? "Возврат арендатору не прошёл: " + paygineErr
                                : "Возврат арендатору не прошёл.");
                        if (paygineErr != null && !paygineErr.isBlank()) {
                            out.put("paygine_error", paygineErr);
                        }
                        out.put("amount_rub", leftover.toPlainString());
                    } else {
                        Optional<BigDecimal> after = escrowPaymentService.livePiggyBalanceRub(d.getId());
                        if (after.isPresent() && after.get().compareTo(new BigDecimal("1.00")) > 0) {
                            BigDecimal feesLeft = nz(escrowPaymentService.platformFeesDueRub(d));
                            if (after.get().subtract(feesLeft).compareTo(new BigDecimal("1.00")) > 0) {
                                warnings.add("В Кубышке ещё " + after.get().toPlainString()
                                        + " ₽ — при необходимости нажмите «Вернуть ВСЮ Кубышку».");
                            }
                        }
                        paidOut = paidOut.add(leftover);
                    }
                }
            } else {
                BigDecimal deposit = nz(d.getEscrowDepositRub());
                if (deposit.compareTo(BigDecimal.ZERO) > 0) {
                    walletService.releaseRentalDepositToTenant(
                            d.getTenantId(), deposit, d.getId(), d.getRentalListingId(),
                            "Админ: возврат залога при завершении — " + reason);
                }
            }
        }
        d.setStatus("completed");
        d.setCompletedAt(Instant.now());
        d.setRentalNextChargeAt(null);
        if (d.getDepositHoldStatus() != null
                && !"succeeded".equalsIgnoreCase(d.getDepositHoldStatus())
                && !"captured".equalsIgnoreCase(d.getDepositHoldStatus())) {
            d.setDepositHoldStatus("cancelled");
        }
        Deal saved = dealRepository.save(d);
        adminAuditService.log(adminId, "deal_complete_rental", dealId, d.getTenantId(), paidOut, reason, null);
        out.put("ok", true);
        out.put("amount_rub", paidOut.toPlainString());
        out.put("deal", AdminDealMapper.toDetail(saved));
        out.putAll(moneySnapshot(saved));
        if (!warnings.isEmpty()) {
            out.put("forced", true);
            out.put("warnings", warnings);
            out.put("message", "Сделка завершена принудительно. Внимание: " + String.join(" ", warnings));
        } else {
            out.put("message", "Сделка завершена, деньги переведены.");
        }
        return out;
    }

    /**
     * Решение спора администратором.
     *
     * @param resolution refund_initiator (возврат средств плательщику: арендатору/заказчику) |
     *                   payout_respondent (выплата получателю: арендодателю/исполнителю, для аренды —
     *                   включая компенсацию из залога) |
     *                   rejected (спор отклонён, сделка возвращается в прежний статус)
     */
    /**
     * Результат решения спора с явным ok/error (для inbox). {@link #resolveDispute} — совместимая обёртка.
     */
    @Transactional
    public Map<String, Object> resolveDisputeResult(UUID adminId, UUID dealId, String resolution, String comment) {
        Map<String, Object> out = new LinkedHashMap<>();
        Optional<Deal> saved = resolveDispute(adminId, dealId, resolution, comment, out);
        if (saved.isPresent()) {
            out.put("ok", true);
            out.put("deal_id", saved.get().getId().toString());
            out.put("deal_status", saved.get().getStatus());
        } else if (!out.containsKey("ok")) {
            out.put("ok", false);
            out.put("error", out.getOrDefault("error", "dispute_resolve_failed"));
            if (!out.containsKey("message")) {
                out.put("message", "Не удалось решить спор. Проверьте статус сделки.");
            }
        }
        return out;
    }

    @Transactional
    public Optional<Deal> resolveDispute(UUID adminId, UUID dealId, String resolution, String comment) {
        return resolveDispute(adminId, dealId, resolution, comment, null);
    }

    private Optional<Deal> resolveDispute(UUID adminId, UUID dealId, String resolution, String comment,
                                          Map<String, Object> errOut) {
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
                BigDecimal frozenRemaining = rentalFrozenRemaining(d);
                Optional<BigDecimal> live = escrowPaymentService.livePiggyBalanceRub(d.getId());
                BigDecimal piggy = live.filter(v -> v.compareTo(BigDecimal.ZERO) > 0)
                        .orElse(nz(escrowPaymentService.escrowRemainingRub(d.getId())));
                BigDecimal toRefund = RentalCardPaymentService.isPaygineRail(d.getPaymentRail())
                        ? piggy : frozenRemaining;
                if (toRefund.compareTo(BigDecimal.ZERO) > 0) {
                    if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
                        if (!escrowPaymentService.refundHeldEscrowPriority(
                                d.getId(), toRefund,
                                "Решение спора: возврат арендатору" + (cmt.isEmpty() ? "" : " — " + cmt),
                                PaygineKubyshkaEscrowProvider.uniqueKey(d.getId(), "adr"))) {
                            return Optional.empty();
                        }
                    } else if (d.getTenantId() != null) {
                    walletService.releaseRentalEscrowFullRefundToTenant(
                                d.getTenantId(), toRefund, d.getId(), d.getRentalListingId(),
                            "Решение спора: возврат арендатору" + (cmt.isEmpty() ? "" : " — " + cmt));
                    }
                }
                d.setStatus("cancelled");
            } else {
                // В пользу арендодателя: период/доставка из Кубышки + компенсация из залога.
                if (d.getTenantId() != null && d.getLandlordId() != null) {
                    PayoutMoved due = payoutLandlordTarget(d, "landlord_due",
                            "Решение спора в пользу арендодателя");
                    if (!due.ok()) {
                        return Optional.empty();
                    }
                    d = dealRepository.findById(dealId).orElse(d);
                    BigDecimal deposit = nz(d.getEscrowDepositRub());
                    if (deposit.compareTo(BigDecimal.ZERO) > 0) {
                        if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
                            if (!escrowPaymentService.payoutHeldNoCommission(
                                    d.getId(), d.getLandlordId(), deposit,
                                    PaygineKubyshkaEscrowProvider.uniqueKey(d.getId(), "keep"))) {
                                return Optional.empty();
                            }
                        } else {
                        walletService.payDepositCompensationToLandlord(
                                d.getTenantId(), d.getLandlordId(), deposit,
                                d.getId(), d.getRentalListingId(),
                                "Решение спора: компенсация из залога" + (cmt.isEmpty() ? "" : " — " + cmt));
                        }
                    }
                }
                d.setStatus("completed");
            }
            d.setCompletedAt(Instant.now());
            d.setRentalNextChargeAt(null);
        } else if ("task".equals(d.getDealType())) {
            // refund/payout через legacy Wallet запрещены для всех task-сделок.
            Optional<String> blocked = legacyWalletBlockedReasonForTask(d);
            if (blocked.isPresent()) {
                if (errOut != null) {
                    errOut.put("ok", false);
                    errOut.put("error", errorCodeForWalletBlock(blocked.get()));
                    errOut.put("message", blocked.get());
                    errOut.put("deal_status", d.getStatus());
                }
                return Optional.empty();
            }
            return Optional.empty();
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

    /**
     * Любая task-сделка: закрытие через legacy Wallet запрещено.
     * Paygine с открытым escrow/pending money — отдельное сообщение для сверки.
     * Не создаёт новых Paygine-операций.
     */
    Optional<String> legacyWalletBlockedReasonForTask(Deal d) {
        if (d == null || !"task".equals(d.getDealType())) {
            return Optional.empty();
        }
        boolean paygine = RentalCardPaymentService.isPaygineRail(d.getPaymentRail());
        if (paygine) {
            boolean open = escrowPaymentService.dealHasOpenFinancialObligation(d.getId())
                    || escrowPaymentService.isEscrowHeld(d.getId());
            boolean moneyPendingOrBlocked = taskIncidentMoneyPendingOrBlocked(d.getId());
            if (open || moneyPendingOrBlocked) {
                return Optional.of(MSG_PAYGINE_TASK_WALLET_FORBIDDEN
                        + " (open_obligation=" + open
                        + ", money_pending_or_blocked=" + moneyPendingOrBlocked + ")");
            }
            // Paygine без открытых обязательств: всё равно не через Wallet —
            // закрытие уже должно было пройти settle; повторный Wallet-путь запрещён.
            return Optional.of(MSG_LEGACY_WALLET_RETIRED);
        }
        return Optional.of(MSG_LEGACY_WALLET_RETIRED);
    }

    private boolean taskIncidentMoneyPendingOrBlocked(UUID dealId) {
        if (dealId == null || supportIncidentRepository == null) {
            return false;
        }
        return supportIncidentRepository.findByDealIdOrderByCreatedAtDesc(dealId).stream()
                .map(SupportIncident::getMoneyStatus)
                .filter(Objects::nonNull)
                .anyMatch(ms -> SupportIncident.MONEY_PENDING.equals(ms)
                        || SupportIncident.MONEY_BLOCKED_HOLD.equals(ms));
    }

    private static String errorCodeForWalletBlock(String message) {
        if (message != null && message.startsWith("Операционный legacy Wallet")) {
            return ERR_LEGACY_WALLET_RETIRED;
        }
        return ERR_PAYGINE_TASK_WALLET_FORBIDDEN;
    }
}
