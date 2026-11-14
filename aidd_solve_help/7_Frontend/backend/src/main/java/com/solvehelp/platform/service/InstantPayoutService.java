package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserBeneficiary;
import com.solvehelp.platform.domain.UserPaymentMethod;
import com.solvehelp.platform.domain.WalletPayoutRequest;
import com.solvehelp.platform.payment.PaymentProvider;
import com.solvehelp.platform.repository.UserBeneficiaryRepository;
import com.solvehelp.platform.repository.UserPaymentMethodRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.repository.WalletPayoutRequestRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Мгновенная выплата заработка пользователю на карту/СБП/счёт.
 * Деньги не копятся на балансе кошелька: на расчётном счёте Оператора остаётся только комиссия.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InstantPayoutService {

    private final PaymentProvider paymentProvider;
    private final UserBeneficiaryRepository beneficiaryRepository;
    private final UserPaymentMethodRepository paymentMethodRepository;
    private final UserRepository userRepository;
    private final WalletPayoutRequestRepository payoutRepository;
    private final WalletLedgerService walletLedgerService;
    private final PlatformFinanceProperties financeProperties;

    public record Dest(String type, String raw, String masked, String bankId, String bankName) {
        public Dest(String type, String raw, String masked) {
            this(type, raw, masked, null, null);
        }
    }

    /** СБП: сначала кошелёк (основной или сохранённый), затем бенефициар. */
    @Transactional(readOnly = true)
    public Optional<Dest> resolveSbpDestination(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        Optional<UserPaymentMethod> primary = paymentMethodRepository.findFirstByUserIdAndPrimaryTrue(userId);
        if (primary.isPresent()) {
            Optional<CardPaymentsService.SbpPayout> sbp = CardPaymentsService.parseSbp(primary.get());
            if (sbp.isPresent()) {
                return Optional.of(toSbpDest(sbp.get()));
            }
        }
        Optional<CardPaymentsService.SbpPayout> saved = paymentMethodRepository
                .findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).stream()
                .map(CardPaymentsService::parseSbp)
                .flatMap(Optional::stream)
                .findFirst();
        if (saved.isPresent()) {
            return Optional.of(toSbpDest(saved.get()));
        }
        Optional<UserBeneficiary> ben = beneficiaryRepository.findById(userId);
        if (ben.isPresent()) {
            UserBeneficiary b = ben.get();
            String type = b.getPayoutType() != null ? b.getPayoutType().trim().toLowerCase() : "";
            if ("sbp".equals(type) && b.getPayoutDestination() != null && b.getPayoutDestination().length() >= 4) {
                return Optional.of(new Dest("sbp", b.getPayoutDestination().trim(),
                        mask("sbp", b.getPayoutDestination().trim())));
            }
        }
        return Optional.empty();
    }

    private static Dest toSbpDest(CardPaymentsService.SbpPayout s) {
        return new Dest("sbp", s.phone(), mask("sbp", s.phone()), s.bankId(), s.bankName());
    }

    /** Реквизиты: основной способ в кошельке, затем бенефициар / legacy-карта. */
    @Transactional(readOnly = true)
    public Optional<Dest> resolveDestination(UUID userId) {
        Optional<UserPaymentMethod> pm = paymentMethodRepository.findFirstByUserIdAndPrimaryTrue(userId);
        if (pm.isPresent()) {
            Optional<CardPaymentsService.SbpPayout> sbp = CardPaymentsService.parseSbp(pm.get());
            if (sbp.isPresent()) {
                return Optional.of(toSbpDest(sbp.get()));
            }
            if (pm.get().getPaymentMethodId() != null && !pm.get().getPaymentMethodId().isBlank()) {
                String yk = "yk:" + pm.get().getPaymentMethodId();
                String last4 = pm.get().getCardLast4() != null ? pm.get().getCardLast4() : "****";
                return Optional.of(new Dest("card", yk, "Карта ···· " + last4));
            }
        }
        Optional<UserBeneficiary> ben = beneficiaryRepository.findById(userId);
        if (ben.isPresent()) {
            UserBeneficiary b = ben.get();
            String type = b.getPayoutType() != null ? b.getPayoutType().trim().toLowerCase() : "";
            if ("account".equals(type) && b.getAccountNumber() != null && b.getAccountNumber().length() >= 20
                    && b.getBankBic() != null && b.getBankBic().length() == 9) {
                String raw = b.getAccountNumber() + "@" + b.getBankBic();
                return Optional.of(new Dest("account", raw, mask("account", b.getAccountNumber())));
            }
            if (("card".equals(type) || "sbp".equals(type))
                    && b.getPayoutDestination() != null && b.getPayoutDestination().length() >= 4) {
                return Optional.of(new Dest(type, b.getPayoutDestination().trim(),
                        mask(type, b.getPayoutDestination().trim())));
            }
        }
        User u = userRepository.findById(userId).orElse(null);
        if (u != null && u.getWalletPaymentMethodId() != null && !u.getWalletPaymentMethodId().isBlank()) {
            String yk = "yk:" + u.getWalletPaymentMethodId();
            String last4 = u.getWalletCardLast4() != null ? u.getWalletCardLast4() : "****";
            return Optional.of(new Dest("card", yk, "Карта ···· " + last4));
        }
        return Optional.empty();
    }

    /**
     * Выплатить net пользователю сразу после заработка.
     * Не увеличивает balanceRub. При сбое — заявка pending для админа (с реальным dest в comment metadata через lookup).
     */
    @Transactional
    public boolean payNow(UUID userId, BigDecimal amount, String title, UUID dealId) {
        if (userId == null || amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        Optional<Dest> destOpt = resolveDestination(userId);
        if (destOpt.isEmpty()) {
            WalletPayoutRequest req = payoutRepository.save(WalletPayoutRequest.builder()
                    .userId(userId)
                    .amountRub(amount)
                    .destinationType("pending")
                    .destination("реквизиты не указаны")
                    .status("pending")
                    .comment("Нужны реквизиты выплат (кошелёк → карта/СБП). Сделка: "
                            + (dealId != null ? dealId : "—"))
                    .createdAt(Instant.now())
                    .build());
            walletLedgerService.record(userId, amount, "DEBIT", "INSTANT_PAYOUT_QUEUED",
                    title != null ? title : "Ожидает реквизиты для выплаты", dealId, null);
            log.warn("Instant payout queued without destination for user {} amount {} req {}",
                    userId, amount, req.getId());
            return false;
        }
        Dest dest = destOpt.get();
        if ("card".equals(dest.type()) && !financeProperties.cardPayoutAllowed(amount)) {
            Optional<Dest> sbp = resolveSbpDestination(userId);
            if (sbp.isPresent()) {
                dest = sbp.get();
            } else {
                User u = userRepository.findByIdForUpdate(userId).orElse(null);
                if (u == null) {
                    return false;
                }
                BigDecimal bal = u.getBalanceRub() != null ? u.getBalanceRub() : BigDecimal.ZERO;
                BigDecimal next = bal.add(amount).setScale(2, RoundingMode.HALF_UP);
                u.setBalanceRub(next);
                userRepository.save(u);
                walletLedgerService.record(userId, amount, "CREDIT", "CARD_PAYOUT_BELOW_MIN",
                        "Сумма ниже минимума вывода на карту ("
                                + financeProperties.cardPayoutMinRub().toPlainString()
                                + " ₽). Укажите СБП или дождитесь накопления.",
                        dealId, null);
                log.info("Card payout held on balance user {} +{} → {} (min {})",
                        userId, amount, next, financeProperties.cardPayoutMinRub());
                if (financeProperties.cardPayoutAllowed(next)) {
                    return flushAvailableBalance(userId);
                }
                return false;
            }
        }
        WalletPayoutRequest req = payoutRepository.save(WalletPayoutRequest.builder()
                .userId(userId)
                .amountRub(amount)
                .destinationType(dest.type())
                .destination(dest.masked())
                .status("processing")
                .comment(dealId != null ? ("deal:" + dealId) : null)
                .createdAt(Instant.now())
                .build());

        Map<String, String> meta = new HashMap<>();
        meta.put("payout_request_id", req.getId().toString());
        if (dealId != null) {
            meta.put("deal_id", dealId.toString());
        }
        String description = title != null && !title.isBlank() ? title : "Выплата Nadoo";
        Optional<PaymentProvider.CreatedPayout> created = paymentProvider.createPayout(
                amount, dest.type(), dest.raw(), description, meta);

        if (created.isPresent()) {
            req.setPayoutId(created.get().payoutId());
            req.setStatus("completed");
            req.setProcessedAt(Instant.now());
            payoutRepository.save(req);
            walletLedgerService.record(userId, amount, "DEBIT", "INSTANT_PAYOUT",
                    description, dealId, null);
            return true;
        }

        req.setStatus("pending");
        req.setComment((req.getComment() != null ? req.getComment() + "; " : "")
                + "Автовыплата через Paygine не прошла — нужен повтор админом");
        payoutRepository.save(req);
        walletLedgerService.record(userId, amount, "DEBIT", "INSTANT_PAYOUT_QUEUED",
                description + " (в очереди)", dealId, null);
        log.warn("Instant payout pending for user {} amount {} — provider returned empty", userId, amount);
        return false;
    }

    /**
     * Списать весь доступный баланс пользователя и сразу выплатить (миграция со старой модели кошелька).
     */
    @Transactional
    public boolean flushAvailableBalance(UUID userId) {
        User u = userRepository.findByIdForUpdate(userId).orElse(null);
        if (u == null) {
            return false;
        }
        BigDecimal bal = u.getBalanceRub() != null ? u.getBalanceRub() : BigDecimal.ZERO;
        if (bal.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        Optional<Dest> destOpt = resolveDestination(userId);
        if (destOpt.isPresent()
                && "card".equals(destOpt.get().type())
                && !financeProperties.cardPayoutAllowed(bal)
                && resolveSbpDestination(userId).isEmpty()) {
            log.info("Skip wallet flush user {}: balance {} < card payout min {}",
                    userId, bal, financeProperties.cardPayoutMinRub());
            return false;
        }
        u.setBalanceRub(BigDecimal.ZERO);
        userRepository.save(u);
        walletLedgerService.record(userId, bal, "DEBIT", "WALLET_BALANCE_FLUSH",
                "Автовывод остатка кошелька", null, null);
        return payNow(userId, bal, "Вывод остатка с кошелька", null);
    }

    /** Админ: повторить выплату с реальными реквизитами из профиля. */
    @Transactional
    public boolean completePending(UUID requestId) {
        WalletPayoutRequest req = payoutRepository.findById(requestId).orElse(null);
        if (req == null || !("pending".equals(req.getStatus()) || "processing".equals(req.getStatus()))) {
            return false;
        }
        Optional<Dest> destOpt = resolveDestination(req.getUserId());
        if (destOpt.isEmpty()) {
            req.setComment("Нет реквизитов у пользователя — выплата невозможна");
            payoutRepository.save(req);
            return false;
        }
        Dest dest = destOpt.get();
        if ("card".equals(dest.type()) && !financeProperties.cardPayoutAllowed(req.getAmountRub())) {
            Optional<Dest> sbp = resolveSbpDestination(req.getUserId());
            if (sbp.isPresent()) {
                dest = sbp.get();
            }
        }
        Optional<PaymentProvider.CreatedPayout> created = paymentProvider.createPayout(
                req.getAmountRub(), dest.type(), dest.raw(),
                "Выплата Nadoo", Map.of("payout_request_id", req.getId().toString()));
        if (created.isEmpty()) {
            req.setDestinationType(dest.type());
            req.setDestination(dest.masked());
            req.setComment("Провайдер не выполнил выплату (проверьте выплаты Best2Pay)");
            payoutRepository.save(req);
            return false;
        }
        req.setPayoutId(created.get().payoutId());
        req.setDestinationType(dest.type());
        req.setDestination(dest.masked());
        req.setStatus("completed");
        req.setProcessedAt(Instant.now());
        payoutRepository.save(req);
        return true;
    }

    private static String mask(String type, String destination) {
        if (destination == null) {
            return "";
        }
        if (destination.startsWith("yk:")) {
            return "Карта Best2Pay";
        }
        String digits = destination.replaceAll("\\D", "");
        if (digits.length() >= 4) {
            String last4 = digits.substring(digits.length() - 4);
            return "sbp".equals(type) ? "СБП ···· " + last4 : "···· " + last4;
        }
        return "····";
    }
}
