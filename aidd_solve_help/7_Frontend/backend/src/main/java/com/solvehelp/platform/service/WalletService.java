package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.PlatformAccount;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.PlatformAccountRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.repository.WalletLedgerEntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/**
 * Кошелёк платформы: доступный баланс ({@link User#getBalanceRub}) и эскроу-заморозка
 * ({@link User#getFrozenBalanceRub}).
 *
 * Гарантии:
 * - все операции с балансом выполняются под пессимистичной блокировкой строки пользователя
 *   (SELECT ... FOR UPDATE), пары пользователей блокируются в детерминированном порядке UUID
 *   во избежание дедлоков;
 * - одношаговые операции по сделке идемпотентны: повторный вызов не создаёт двойного движения денег
 *   (проверка по wallet_ledger_entries(deal_id, category) + частичный уникальный индекс в БД);
 * - комиссия платформы (SERVICE_FEE) накапливается на системном счёте {@link PlatformAccount}.
 */
@Service
@RequiredArgsConstructor
public class WalletService {

    private final UserRepository userRepository;
    private final WalletLedgerService walletLedgerService;
    private final WalletLedgerEntryRepository walletLedgerEntryRepository;
    private final NadoMarketService nadoMarketService;
    private final PlatformAccountRepository platformAccountRepository;
    private final PlatformFinanceProperties financeProperties;

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }

    /** Сервисный сбор по конфигу platform.commission-percent: [0]=к получателю, [1]=сбор. */
    private BigDecimal[] netAndServiceFee(BigDecimal gross) {
        gross = nz(gross).setScale(2, RoundingMode.HALF_UP);
        BigDecimal fee = financeProperties.commissionOf(gross);
        BigDecimal net = gross.subtract(fee);
        return new BigDecimal[]{net, fee};
    }

    /** Пользователь под блокировкой FOR UPDATE. */
    private User lockUser(UUID id) {
        return userRepository.findByIdForUpdate(id).orElse(null);
    }

    /** Пара пользователей под блокировкой в детерминированном порядке UUID (анти-дедлок). */
    private User[] lockPair(UUID first, UUID second) {
        User a;
        User b;
        if (first.compareTo(second) <= 0) {
            a = lockUser(first);
            b = lockUser(second);
        } else {
            b = lockUser(second);
            a = lockUser(first);
        }
        return new User[]{a, b};
    }

    /** Комиссия платформы — на системный счёт (строка id=1 под блокировкой). */
    private void creditPlatformCommission(BigDecimal fee) {
        if (fee == null || fee.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        PlatformAccount acc = platformAccountRepository
                .findByIdForUpdate(PlatformAccount.PLATFORM_ACCOUNT_ID)
                .orElseGet(() -> PlatformAccount.builder()
                        .id(PlatformAccount.PLATFORM_ACCOUNT_ID)
                        .balanceRub(BigDecimal.ZERO)
                        .updatedAt(Instant.now())
                        .build());
        acc.setBalanceRub(nz(acc.getBalanceRub()).add(fee));
        acc.setUpdatedAt(Instant.now());
        platformAccountRepository.save(acc);
    }

    /** Накопленная комиссия платформы (для админки/CEO-дашборда). */
    @Transactional(readOnly = true)
    public BigDecimal platformCommissionBalance() {
        return platformAccountRepository.findById(PlatformAccount.PLATFORM_ACCOUNT_ID)
                .map(a -> nz(a.getBalanceRub()))
                .orElse(BigDecimal.ZERO);
    }

    private boolean alreadyRecorded(UUID dealId, String category) {
        return dealId != null && walletLedgerEntryRepository.existsByDealIdAndCategory(dealId, category);
    }

    /**
     * Эскроу с номинального счёта: увеличивает frozen без списания balance (деньги на счёте банка, не ИП).
     * Идемпотентно по (deal_id, NOMINAL_ESCROW_HELD).
     */
    @Transactional
    public boolean secureNominalEscrowForTask(UUID userId, BigDecimal amount, UUID dealId,
                                              UUID taskListingId, String ledgerTitle) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        if (alreadyRecorded(dealId, "NOMINAL_ESCROW_HELD")) {
            return true;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        User u = lockUser(userId);
        if (u == null) {
            return false;
        }
        u.setFrozenBalanceRub(nz(u.getFrozenBalanceRub()).add(amount));
        userRepository.save(u);
        walletLedgerService.record(userId, amount, "DEBIT", "NOMINAL_ESCROW_HELD",
                ledgerTitle != null ? ledgerTitle : "Эскроу на номинальном счёте", dealId, taskListingId);
        return true;
    }

    /**
     * Эскроу аренды с номинального счёта (залог + период + доставка).
     */
    @Transactional
    public boolean secureNominalEscrowForRental(UUID tenantId, BigDecimal deposit, BigDecimal firstPeriod,
                                                BigDecimal delivery, UUID dealId, UUID rentalListingId,
                                                String listingTitle) {
        BigDecimal d = nz(deposit).setScale(2, RoundingMode.HALF_UP);
        BigDecimal f = nz(firstPeriod).setScale(2, RoundingMode.HALF_UP);
        BigDecimal del = nz(delivery).setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = d.add(f).add(del);
        if (total.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        if (alreadyRecorded(dealId, "NOMINAL_ESCROW_HELD")) {
            return true;
        }
        User u = lockUser(tenantId);
        if (u == null) {
            return false;
        }
        u.setFrozenBalanceRub(nz(u.getFrozenBalanceRub()).add(total));
        userRepository.save(u);
        String shortT = listingTitle != null ? listingTitle : "Аренда";
        walletLedgerService.record(tenantId, total, "DEBIT", "NOMINAL_ESCROW_HELD",
                "Эскроу (номинал): " + shortT, dealId, null, rentalListingId);
        if (d.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(tenantId, d, "DEBIT", "RENTAL_FREEZE_DEPOSIT",
                    "Заморозка: залог — " + shortT, dealId, null, rentalListingId);
        }
        if (f.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(tenantId, f, "DEBIT", "RENTAL_FREEZE_RENT",
                    "Заморозка: первый период — " + shortT, dealId, null, rentalListingId);
        }
        if (del.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(tenantId, del, "DEBIT", "RENTAL_FREEZE_DELIVERY",
                    "Заморозка: доставка — " + shortT, dealId, null, rentalListingId);
        }
        return true;
    }

    /**
     * Перевод из доступного баланса в заморозку (семейные задания и legacy).
     */
    @Transactional
    public boolean freezeTaskEscrow(UUID userId, BigDecimal amount, UUID taskListingId, String ledgerTitle) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        User u = lockUser(userId);
        if (u == null) {
            return false;
        }
        BigDecimal bal = nz(u.getBalanceRub());
        BigDecimal fr = nz(u.getFrozenBalanceRub());
        if (bal.compareTo(amount) < 0) {
            return false;
        }
        u.setBalanceRub(bal.subtract(amount));
        u.setFrozenBalanceRub(fr.add(amount));
        userRepository.save(u);
        walletLedgerService.record(userId, amount, "DEBIT", "TASK_ESCROW_FREEZE",
                ledgerTitle != null ? ledgerTitle : "Заморозка под задание", null, taskListingId);
        return true;
    }

    /**
     * Возврат из заморозки в доступный баланс (снятие объявления с публикации без активной сделки).
     */
    @Transactional
    public void unfreezeTaskEscrow(UUID userId, BigDecimal amount, UUID taskListingId, String ledgerTitle) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        User u = lockUser(userId);
        if (u == null) {
            return;
        }
        BigDecimal bal = nz(u.getBalanceRub());
        BigDecimal fr = nz(u.getFrozenBalanceRub());
        BigDecimal release = amount.min(fr);
        u.setFrozenBalanceRub(fr.subtract(release));
        u.setBalanceRub(bal.add(release));
        userRepository.save(u);
        walletLedgerService.record(userId, release, "CREDIT", "TASK_ESCROW_RELEASE",
                ledgerTitle != null ? ledgerTitle : "Возврат из заморозки", null, taskListingId);
    }

    /**
     * Списание с заморозки (и при необходимости с доступного баланса — для сделок до введения эскроу)
     * и зачисление исполнителю. Идемпотентно по (deal_id, TASK_PAY_OUT).
     */
    @Transactional
    public boolean payExecutorFromTaskEscrow(UUID customerId, UUID executorId, BigDecimal amount,
                                            UUID dealId, UUID taskListingId,
                                            String customerTitle, String executorTitle) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        if (alreadyRecorded(dealId, "TASK_PAY_OUT")) {
            return true;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        User[] pair = lockPair(customerId, executorId);
        User customer = pair[0];
        User executor = pair[1];
        if (customer == null || executor == null) {
            return false;
        }
        BigDecimal fr = nz(customer.getFrozenBalanceRub());
        BigDecimal bal = nz(customer.getBalanceRub());
        BigDecimal fromFrozen = fr.min(amount);
        BigDecimal rest = amount.subtract(fromFrozen);
        if (bal.compareTo(rest) < 0) {
            return false;
        }
        customer.setFrozenBalanceRub(fr.subtract(fromFrozen));
        customer.setBalanceRub(bal.subtract(rest));
        BigDecimal[] split = netAndServiceFee(amount);
        BigDecimal netToExecutor = split[0];
        BigDecimal serviceFee = split[1];
        executor.setBalanceRub(nz(executor.getBalanceRub()).add(netToExecutor));
        userRepository.save(customer);
        userRepository.save(executor);
        walletLedgerService.record(customerId, amount, "DEBIT", "TASK_PAY_OUT",
                customerTitle != null ? customerTitle : "Оплата исполнителю по заданию", dealId, taskListingId);
        walletLedgerService.record(executorId, netToExecutor, "CREDIT", "TASK_EARN",
                executorTitle != null ? executorTitle : "Вознаграждение по заданию", dealId, taskListingId);
        if (serviceFee.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(executorId, serviceFee, "DEBIT", "SERVICE_FEE",
                    "Сервисный сбор", dealId, taskListingId, null);
            creditPlatformCommission(serviceFee);
        }
        return true;
    }

    /**
     * Бронь аренды: одна заморозка на балансе, в кошельке — отдельные строки: залог, аренда первого периода, доставка.
     * Идемпотентно по (deal_id, RENTAL_FREEZE_RENT/DEPOSIT/DELIVERY).
     */
    @Transactional
    public boolean freezeRentalBookingSplit(UUID tenantId,
                                            BigDecimal deposit,
                                            BigDecimal firstPeriod,
                                            BigDecimal delivery,
                                            UUID dealId,
                                            UUID rentalListingId,
                                            String listingTitle) {
        BigDecimal d = nz(deposit).setScale(2, RoundingMode.HALF_UP);
        BigDecimal f = nz(firstPeriod).setScale(2, RoundingMode.HALF_UP);
        BigDecimal del = nz(delivery).setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = d.add(f).add(del);
        if (total.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        if (alreadyRecorded(dealId, "RENTAL_FREEZE_RENT")
                || alreadyRecorded(dealId, "RENTAL_FREEZE_DEPOSIT")
                || alreadyRecorded(dealId, "RENTAL_FREEZE_DELIVERY")) {
            return true;
        }
        User u = lockUser(tenantId);
        if (u == null) {
            return false;
        }
        BigDecimal bal = nz(u.getBalanceRub());
        BigDecimal fr = nz(u.getFrozenBalanceRub());
        if (bal.compareTo(total) < 0) {
            return false;
        }
        u.setBalanceRub(bal.subtract(total));
        u.setFrozenBalanceRub(fr.add(total));
        userRepository.save(u);
        String shortT = listingTitle != null ? listingTitle : "Аренда";
        if (d.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(tenantId, d, "DEBIT", "RENTAL_FREEZE_DEPOSIT",
                    "Заморозка: залог — " + shortT, dealId, null, rentalListingId);
        }
        if (f.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(tenantId, f, "DEBIT", "RENTAL_FREEZE_RENT",
                    "Заморозка: первый период аренды — " + shortT, dealId, null, rentalListingId);
        }
        if (del.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(tenantId, del, "DEBIT", "RENTAL_FREEZE_DELIVERY",
                    "Заморозка: доставка — " + shortT, dealId, null, rentalListingId);
        }
        return true;
    }

    /**
     * После передачи вещи: с заморозки арендатора — арендодателю, отдельно аренда и доставка (разные проводки).
     * Идемпотентно по (deal_id, RENTAL_PAYOUT_RENT/RENTAL_PAYOUT_DELIVERY).
     */
    @Transactional
    public boolean payLandlordFromRentalFrozenSplit(UUID tenantId, UUID landlordId,
                                                    BigDecimal rentAmount, BigDecimal deliveryAmount,
                                                    UUID dealId, UUID rentalListingId,
                                                    String listingShortTitle) {
        BigDecimal rent = nz(rentAmount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal del = nz(deliveryAmount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal sum = rent.add(del);
        if (sum.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        if (alreadyRecorded(dealId, "RENTAL_PAYOUT_RENT") || alreadyRecorded(dealId, "RENTAL_PAYOUT_DELIVERY")) {
            return true;
        }
        User[] pair = lockPair(tenantId, landlordId);
        User tenant = pair[0];
        User landlord = pair[1];
        if (tenant == null || landlord == null) {
            return false;
        }
        BigDecimal fr = nz(tenant.getFrozenBalanceRub());
        if (fr.compareTo(sum) < 0) {
            return false;
        }
        BigDecimal[] rentSplit = netAndServiceFee(rent);
        BigDecimal[] delSplit = netAndServiceFee(del);
        BigDecimal netToLandlord = rentSplit[0].add(delSplit[0]);
        tenant.setFrozenBalanceRub(fr.subtract(sum));
        landlord.setBalanceRub(nz(landlord.getBalanceRub()).add(netToLandlord));
        userRepository.save(tenant);
        userRepository.save(landlord);
        String t = listingShortTitle != null ? listingShortTitle : "аренда";
        if (rent.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(tenantId, rent, "DEBIT", "RENTAL_PAYOUT_RENT",
                    "С заморозки: аренда за период — " + t, dealId, null, rentalListingId);
            walletLedgerService.record(landlordId, rentSplit[0], "CREDIT", "RENTAL_EARN_RENT",
                    "Доход: аренда (первый период) — " + t, dealId, null, rentalListingId);
            if (rentSplit[1].compareTo(BigDecimal.ZERO) > 0) {
                walletLedgerService.record(landlordId, rentSplit[1], "DEBIT", "SERVICE_FEE",
                        "Сервисный сбор — аренда", dealId, null, rentalListingId);
                creditPlatformCommission(rentSplit[1]);
            }
        }
        if (del.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(tenantId, del, "DEBIT", "RENTAL_PAYOUT_DELIVERY",
                    "С заморозки: доставка — " + t, dealId, null, rentalListingId);
            walletLedgerService.record(landlordId, delSplit[0], "CREDIT", "RENTAL_EARN_DELIVERY",
                    "Доход: доставка — " + t, dealId, null, rentalListingId);
            if (delSplit[1].compareTo(BigDecimal.ZERO) > 0) {
                walletLedgerService.record(landlordId, delSplit[1], "DEBIT", "SERVICE_FEE",
                        "Сервисный сбор — доставка", dealId, null, rentalListingId);
                creditPlatformCommission(delSplit[1]);
            }
        }
        return true;
    }

    /**
     * Продление аренды: списание с доступного баланса арендатора (не с заморозки залога).
     * Не идемпотентно по deal_id — продления повторяются по периодам.
     */
    @Transactional
    public boolean transferRentRenewalFromBalance(UUID tenantId, UUID landlordId, BigDecimal amount,
                                                  UUID dealId, UUID rentalListingId,
                                                  String periodLabel, String listingShortTitle) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        User[] pair = lockPair(tenantId, landlordId);
        User tenant = pair[0];
        User landlord = pair[1];
        if (tenant == null || landlord == null) {
            return false;
        }
        BigDecimal bal = nz(tenant.getBalanceRub());
        if (bal.compareTo(amount) < 0) {
            return false;
        }
        BigDecimal[] split = netAndServiceFee(amount);
        BigDecimal netToLandlord = split[0];
        BigDecimal fee = split[1];
        tenant.setBalanceRub(bal.subtract(amount));
        landlord.setBalanceRub(nz(landlord.getBalanceRub()).add(netToLandlord));
        userRepository.save(tenant);
        userRepository.save(landlord);
        String t = listingShortTitle != null ? listingShortTitle : "аренда";
        String label = periodLabel != null ? periodLabel : "период";
        walletLedgerService.record(tenantId, amount, "DEBIT", "RENTAL_RENEWAL_PAY",
                "Автопродление: " + label + " — " + t, dealId, null, rentalListingId);
        walletLedgerService.record(landlordId, netToLandlord, "CREDIT", "RENTAL_RENEWAL_EARN",
                "Доход: продление (" + label + ") — " + t, dealId, null, rentalListingId);
        if (fee.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(landlordId, fee, "DEBIT", "SERVICE_FEE",
                    "Сервисный сбор — продление аренды", dealId, null, rentalListingId);
            creditPlatformCommission(fee);
        }
        return true;
    }

    /**
     * Возврат залога на доступный баланс арендатора после приёмки возврата.
     * Идемпотентно по (deal_id, RENTAL_DEPOSIT_RELEASE).
     */
    @Transactional
    public boolean releaseRentalDepositToTenant(UUID tenantId, BigDecimal depositAmount, UUID dealId, UUID rentalListingId, String title) {
        if (depositAmount == null || depositAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        if (alreadyRecorded(dealId, "RENTAL_DEPOSIT_RELEASE")) {
            return true;
        }
        depositAmount = depositAmount.setScale(2, RoundingMode.HALF_UP);
        User u = lockUser(tenantId);
        if (u == null) {
            return false;
        }
        BigDecimal fr = nz(u.getFrozenBalanceRub());
        BigDecimal release = depositAmount.min(fr);
        u.setFrozenBalanceRub(fr.subtract(release));
        u.setBalanceRub(nz(u.getBalanceRub()).add(release));
        userRepository.save(u);
        walletLedgerService.record(tenantId, release, "CREDIT", "RENTAL_DEPOSIT_RELEASE",
                title != null ? title : "Возврат залога с заморозки", dealId, null, rentalListingId);
        return true;
    }

    /**
     * Выкуп: разморозить весь остаток на баланс арендатора, затем списать выкуп с баланса арендодателю.
     * Идемпотентно по (deal_id, RENTAL_BUYOUT).
     */
    @Transactional
    public boolean rentalBuyout(UUID tenantId, UUID landlordId, BigDecimal buyoutPrice, BigDecimal frozenRemaining,
                               UUID dealId, UUID rentalListingId, String shortTitle) {
        if (buyoutPrice == null || buyoutPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        if (alreadyRecorded(dealId, "RENTAL_BUYOUT")) {
            return true;
        }
        buyoutPrice = buyoutPrice.setScale(2, RoundingMode.HALF_UP);
        frozenRemaining = frozenRemaining != null ? frozenRemaining.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        User[] pair = lockPair(tenantId, landlordId);
        User tenant = pair[0];
        User landlord = pair[1];
        if (tenant == null || landlord == null) {
            return false;
        }
        BigDecimal fr = nz(tenant.getFrozenBalanceRub());
        BigDecimal unfreeze = frozenRemaining.min(fr);
        BigDecimal bal = nz(tenant.getBalanceRub());
        if (bal.add(unfreeze).compareTo(buyoutPrice) < 0) {
            return false;
        }
        tenant.setFrozenBalanceRub(fr.subtract(unfreeze));
        tenant.setBalanceRub(bal.add(unfreeze));
        bal = nz(tenant.getBalanceRub());
        BigDecimal[] buySplit = netAndServiceFee(buyoutPrice);
        BigDecimal netBuyout = buySplit[0];
        BigDecimal buyFee = buySplit[1];
        tenant.setBalanceRub(bal.subtract(buyoutPrice));
        landlord.setBalanceRub(nz(landlord.getBalanceRub()).add(netBuyout));
        userRepository.save(tenant);
        userRepository.save(landlord);
        if (unfreeze.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(tenantId, unfreeze, "CREDIT", "RENTAL_ESCROW_RELEASE",
                    "Разморозка перед выкупом", dealId, null, rentalListingId);
        }
        walletLedgerService.record(tenantId, buyoutPrice, "DEBIT", "RENTAL_BUYOUT",
                "Выкуп: " + (shortTitle != null ? shortTitle : "вещь"), dealId, null, rentalListingId);
        walletLedgerService.record(landlordId, netBuyout, "CREDIT", "RENTAL_BUYOUT_IN",
                "Оплата выкупа от арендатора", dealId, null, rentalListingId);
        if (buyFee.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(landlordId, buyFee, "DEBIT", "SERVICE_FEE",
                    "Сервисный сбор — выкуп", dealId, null, rentalListingId);
            creditPlatformCommission(buyFee);
        }
        return true;
    }

    /**
     * Полный возврат заморозки по отменённой аренде на доступный баланс арендатора.
     * Идемпотентно по (deal_id, RENTAL_CANCEL_REFUND).
     */
    @Transactional
    public boolean releaseRentalEscrowFullRefundToTenant(UUID tenantId, BigDecimal total,
                                                         UUID dealId, UUID rentalListingId, String title) {
        if (total == null || total.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        if (alreadyRecorded(dealId, "RENTAL_CANCEL_REFUND")) {
            return true;
        }
        total = total.setScale(2, RoundingMode.HALF_UP);
        User u = lockUser(tenantId);
        if (u == null) {
            return false;
        }
        BigDecimal fr = nz(u.getFrozenBalanceRub());
        BigDecimal release = total.min(fr);
        if (release.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        u.setFrozenBalanceRub(fr.subtract(release));
        u.setBalanceRub(nz(u.getBalanceRub()).add(release));
        userRepository.save(u);
        walletLedgerService.record(tenantId, release, "CREDIT", "RENTAL_CANCEL_REFUND",
                title != null ? title : "Возврат заморозки при отмене аренды", dealId, null, rentalListingId);
        return true;
    }

    /**
     * Штраф с арендодателя при отмене самовывоза арендатором (доля по конфигу platform.cancellation-penalty-percent).
     * Удерживается с доступного баланса и при нехватке — с заморозки.
     *
     * @return фактически списанная сумма
     */
    @Transactional
    public BigDecimal chargeLandlordCancelPenalty(UUID landlordId, BigDecimal penalty,
                                                  UUID dealId, UUID rentalListingId, String title) {
        if (penalty == null || penalty.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        penalty = penalty.setScale(2, RoundingMode.HALF_UP);
        User u = lockUser(landlordId);
        if (u == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal bal = nz(u.getBalanceRub());
        BigDecimal fr = nz(u.getFrozenBalanceRub());
        BigDecimal fromBalance = penalty.min(bal);
        BigDecimal fromFrozen = penalty.subtract(fromBalance).min(fr);
        BigDecimal take = fromBalance.add(fromFrozen);
        if (take.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        u.setBalanceRub(bal.subtract(fromBalance));
        u.setFrozenBalanceRub(fr.subtract(fromFrozen));
        userRepository.save(u);
        walletLedgerService.record(landlordId, take, "DEBIT", "RENTAL_CANCEL_PENALTY",
                title != null ? title : "Удержание при отмене самовывоза арендатором", dealId, null, rentalListingId);
        return take;
    }

    /**
     * Семейное задание: списание заморозки/баланса родителя, выплата ребёнку (за вычетом комиссии),
     * начисление надликов (по целым рублям выплаты, мин. 1).
     */
    @Transactional
    public boolean settleChildTaskReward(UUID parentId, UUID childId, BigDecimal grossReward, UUID childTaskId) {
        if (grossReward == null || grossReward.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        grossReward = grossReward.setScale(2, RoundingMode.HALF_UP);
        BigDecimal fee = financeProperties.commissionOf(grossReward);
        BigDecimal toChildRub = grossReward.subtract(fee);
        User[] pair = lockPair(parentId, childId);
        User parent = pair[0];
        User child = pair[1];
        if (parent == null || child == null) {
            return false;
        }
        BigDecimal fr = nz(parent.getFrozenBalanceRub());
        BigDecimal bal = nz(parent.getBalanceRub());
        BigDecimal fromFrozen = fr.min(grossReward);
        BigDecimal rest = grossReward.subtract(fromFrozen);
        if (bal.compareTo(rest) < 0) {
            return false;
        }
        parent.setFrozenBalanceRub(fr.subtract(fromFrozen));
        parent.setBalanceRub(bal.subtract(rest));
        child.setBalanceRub(nz(child.getBalanceRub()).add(toChildRub));
        int nd = toChildRub.intValue();
        if (nd < 1) {
            nd = 1;
        }
        nadoMarketService.creditNadliksForCurrentMascot(child, nd);
        userRepository.save(parent);
        userRepository.save(child);
        walletLedgerService.record(parentId, grossReward, "DEBIT", "CHILD_TASK_PAY",
                "Оплата семейного задания", null, childTaskId);
        walletLedgerService.record(childId, toChildRub, "CREDIT", "CHILD_TASK_EARN",
                "Вознаграждение за семейное задание", null, childTaskId);
        if (fee.compareTo(BigDecimal.ZERO) > 0) {
            walletLedgerService.record(childId, fee, "DEBIT", "SERVICE_FEE",
                    "Сервисный сбор", null, childTaskId);
            creditPlatformCommission(fee);
        }
        return true;
    }

    /** Семейное задание: ребёнок отказался, деньги возвращаются из заморозки родителю. */
    @Transactional
    public boolean declineChildTaskAndRelease(UUID parentId, BigDecimal grossReward, UUID childTaskId) {
        if (grossReward == null || grossReward.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        unfreezeTaskEscrow(parentId, grossReward, childTaskId, "Возврат: ребёнок отказался от задания");
        return true;
    }

    /**
     * Штраф исполнителя → заказчику (компенсация) при отмене задания после начала поездки.
     * Удерживается с доступного баланса и при нехватке — с замороженных средств исполнителя.
     *
     * @return фактически списанная сумма
     */
    @Transactional
    public BigDecimal transferTaskCancelPenaltyToCustomer(UUID executorId, UUID customerId, BigDecimal penalty,
                                                          UUID dealId, UUID taskListingId, String title) {
        if (penalty == null || penalty.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        penalty = penalty.setScale(2, RoundingMode.HALF_UP);
        User[] pair = lockPair(executorId, customerId);
        User executor = pair[0];
        User customer = pair[1];
        if (executor == null || customer == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal bal = nz(executor.getBalanceRub());
        BigDecimal fr = nz(executor.getFrozenBalanceRub());
        BigDecimal fromBalance = penalty.min(bal);
        BigDecimal fromFrozen = penalty.subtract(fromBalance).min(fr);
        BigDecimal take = fromBalance.add(fromFrozen);
        if (take.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        executor.setBalanceRub(bal.subtract(fromBalance));
        executor.setFrozenBalanceRub(fr.subtract(fromFrozen));
        customer.setBalanceRub(nz(customer.getBalanceRub()).add(take));
        userRepository.save(executor);
        userRepository.save(customer);
        String t = title != null ? title : "Штраф при отмене задания";
        walletLedgerService.record(executorId, take, "DEBIT", "TASK_CANCEL_PENALTY",
                t, dealId, taskListingId);
        walletLedgerService.record(customerId, take, "CREDIT", "TASK_CANCEL_PENALTY_IN",
                t, dealId, taskListingId);
        return take;
    }

    /**
     * Штраф заказчика → исполнителю (компенсация) при снятии задания с публикации, когда исполнитель уже начал поездку.
     * Списываем с заморозки (если есть) и при необходимости с доступного баланса. Без сервисного сбора.
     *
     * @return true если списание/зачисление выполнено, false если не хватило средств или нет пользователей
     */
    @Transactional
    public boolean payExecutorPenaltyFromTaskEscrowNoFee(UUID customerId, UUID executorId, BigDecimal amount,
                                                         UUID dealId, UUID taskListingId, String title) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        User[] pair = lockPair(customerId, executorId);
        User customer = pair[0];
        User executor = pair[1];
        if (customer == null || executor == null) {
            return false;
        }
        BigDecimal fr = nz(customer.getFrozenBalanceRub());
        BigDecimal bal = nz(customer.getBalanceRub());
        BigDecimal fromFrozen = fr.min(amount);
        BigDecimal rest = amount.subtract(fromFrozen);
        if (bal.compareTo(rest) < 0) {
            return false;
        }
        customer.setFrozenBalanceRub(fr.subtract(fromFrozen));
        customer.setBalanceRub(bal.subtract(rest));
        executor.setBalanceRub(nz(executor.getBalanceRub()).add(amount));
        userRepository.save(customer);
        userRepository.save(executor);
        String t = title != null ? title : "Штраф заказчика: отмена/снятие задания";
        walletLedgerService.record(customerId, amount, "DEBIT", "TASK_CUSTOMER_CANCEL_PENALTY",
                t, dealId, taskListingId);
        walletLedgerService.record(executorId, amount, "CREDIT", "TASK_CUSTOMER_CANCEL_PENALTY_IN",
                t, dealId, taskListingId);
        return true;
    }

    /**
     * Строгое удержание штрафа исполнителя в пользу заказчика: либо штраф списывается ПОЛНОСТЬЮ
     * (с доступного баланса, при нехватке — с замороженных средств), либо операция отклоняется.
     * Используется при добровольной отмене исполнителем — без полной оплаты штрафа отмена невозможна.
     *
     * @return true если штраф удержан полностью; false если средств не хватает (отмену блокировать)
     */
    @Transactional
    public boolean transferTaskCancelPenaltyToCustomerStrict(UUID executorId, UUID customerId, BigDecimal penalty,
                                                             UUID dealId, UUID taskListingId, String title) {
        if (penalty == null || penalty.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        penalty = penalty.setScale(2, RoundingMode.HALF_UP);
        User[] pair = lockPair(executorId, customerId);
        User executor = pair[0];
        User customer = pair[1];
        if (executor == null || customer == null) {
            return false;
        }
        BigDecimal bal = nz(executor.getBalanceRub());
        BigDecimal fr = nz(executor.getFrozenBalanceRub());
        if (bal.add(fr).compareTo(penalty) < 0) {
            return false;
        }
        BigDecimal fromBalance = penalty.min(bal);
        BigDecimal fromFrozen = penalty.subtract(fromBalance);
        executor.setBalanceRub(bal.subtract(fromBalance));
        executor.setFrozenBalanceRub(fr.subtract(fromFrozen));
        customer.setBalanceRub(nz(customer.getBalanceRub()).add(penalty));
        userRepository.save(executor);
        userRepository.save(customer);
        String t = title != null ? title : "Штраф при отмене задания";
        walletLedgerService.record(executorId, penalty, "DEBIT", "TASK_CANCEL_PENALTY",
                t, dealId, taskListingId);
        walletLedgerService.record(customerId, penalty, "CREDIT", "TASK_CANCEL_PENALTY_IN",
                t, dealId, taskListingId);
        return true;
    }

    /**
     * Решение спора в пользу арендодателя: залог (или его часть) с заморозки арендатора
     * перечисляется арендодателю как компенсация. Без сервисного сбора.
     * Идемпотентно по (deal_id, RENTAL_DEPOSIT_COMPENSATION).
     */
    @Transactional
    public boolean payDepositCompensationToLandlord(UUID tenantId, UUID landlordId, BigDecimal amount,
                                                    UUID dealId, UUID rentalListingId, String title) {
        return payDepositCompensationToLandlord(tenantId, landlordId, amount, dealId, rentalListingId, title, null);
    }

    /**
     * Частичная/полная компенсация из залога арендодателю.
     * @param claimId если задан — идемпотентность по claim, иначе по deal (legacy спор).
     */
    @Transactional
    public boolean payDepositCompensationToLandlord(UUID tenantId, UUID landlordId, BigDecimal amount,
                                                    UUID dealId, UUID rentalListingId, String title, UUID claimId) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        String category = claimId != null
                ? "RENTAL_DEPOSIT_COMPENSATION_" + claimId
                : "RENTAL_DEPOSIT_COMPENSATION";
        if (alreadyRecorded(dealId, category)) {
            return true;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        User[] pair = lockPair(tenantId, landlordId);
        User tenant = pair[0];
        User landlord = pair[1];
        if (tenant == null || landlord == null) {
            return false;
        }
        BigDecimal fr = nz(tenant.getFrozenBalanceRub());
        BigDecimal take = amount.min(fr);
        if (take.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        tenant.setFrozenBalanceRub(fr.subtract(take));
        landlord.setBalanceRub(nz(landlord.getBalanceRub()).add(take));
        userRepository.save(tenant);
        userRepository.save(landlord);
        String t = title != null ? title : "Компенсация арендодателю из залога";
        walletLedgerService.record(tenantId, take, "DEBIT", category,
                t, dealId, null, rentalListingId);
        walletLedgerService.record(landlordId, take, "CREDIT", category + "_IN",
                t, dealId, null, rentalListingId);
        return true;
    }
}
