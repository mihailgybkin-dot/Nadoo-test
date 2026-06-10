package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Демо-кошелёк: доступный баланс ({@link User#getBalanceRub}) и заморозка под задания ({@link User#getFrozenBalanceRub}).
 */
@Service
@RequiredArgsConstructor
public class DemoWalletService {

    private final UserRepository userRepository;
    private final WalletLedgerService walletLedgerService;
    private final NadoMarketService nadoMarketService;

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }

    /** 10% сервисный сбор: [0]=к получателю, [1]=сбор */
    private static BigDecimal[] netAndServiceFee(BigDecimal gross) {
        gross = nz(gross).setScale(2, RoundingMode.HALF_UP);
        BigDecimal fee = gross.multiply(new BigDecimal("0.10")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal net = gross.subtract(fee);
        return new BigDecimal[]{net, fee};
    }

    /**
     * Перевод из доступного баланса в заморозку (публикация задания).
     */
    @Transactional
    public boolean freezeTaskEscrow(UUID userId, BigDecimal amount, UUID taskListingId, String ledgerTitle) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        User u = userRepository.findById(userId).orElse(null);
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
        User u = userRepository.findById(userId).orElse(null);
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
     * и зачисление исполнителю.
     */
    @Transactional
    public boolean payExecutorFromTaskEscrow(UUID customerId, UUID executorId, BigDecimal amount,
                                            UUID dealId, UUID taskListingId,
                                            String customerTitle, String executorTitle) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        User customer = userRepository.findById(customerId).orElse(null);
        User executor = userRepository.findById(executorId).orElse(null);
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
        }
        return true;
    }

    /**
     * Бронь аренды: одна заморозка на балансе, в кошельке — отдельные строки: залог, аренда первого периода, доставка.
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
        User u = userRepository.findById(tenantId).orElse(null);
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
        User tenant = userRepository.findById(tenantId).orElse(null);
        User landlord = userRepository.findById(landlordId).orElse(null);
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
            }
        }
        return true;
    }

    /**
     * Продление аренды: списание с доступного баланса арендатора (не с заморозки залога).
     */
    @Transactional
    public boolean transferRentRenewalFromBalance(UUID tenantId, UUID landlordId, BigDecimal amount,
                                                  UUID dealId, UUID rentalListingId,
                                                  String periodLabel, String listingShortTitle) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        User tenant = userRepository.findById(tenantId).orElse(null);
        User landlord = userRepository.findById(landlordId).orElse(null);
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
        }
        return true;
    }

    /**
     * Возврат залога на доступный баланс арендатора после приёмки возврата.
     */
    @Transactional
    public boolean releaseRentalDepositToTenant(UUID tenantId, BigDecimal depositAmount, UUID dealId, UUID rentalListingId, String title) {
        if (depositAmount == null || depositAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        depositAmount = depositAmount.setScale(2, RoundingMode.HALF_UP);
        User u = userRepository.findById(tenantId).orElse(null);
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
     */
    @Transactional
    public boolean rentalBuyout(UUID tenantId, UUID landlordId, BigDecimal buyoutPrice, BigDecimal frozenRemaining,
                               UUID dealId, UUID rentalListingId, String shortTitle) {
        if (buyoutPrice == null || buyoutPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        buyoutPrice = buyoutPrice.setScale(2, RoundingMode.HALF_UP);
        frozenRemaining = frozenRemaining != null ? frozenRemaining.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        User tenant = userRepository.findById(tenantId).orElse(null);
        User landlord = userRepository.findById(landlordId).orElse(null);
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
        }
        return true;
    }

    /**
     * Полный возврат заморозки по отменённой аренде на доступный баланс арендатора.
     */
    @Transactional
    public boolean releaseRentalEscrowFullRefundToTenant(UUID tenantId, BigDecimal total,
                                                         UUID dealId, UUID rentalListingId, String title) {
        if (total == null || total.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        total = total.setScale(2, RoundingMode.HALF_UP);
        User u = userRepository.findById(tenantId).orElse(null);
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
     * Штраф с баланса арендодателя при отмене самовывоза арендатором (до 50% стоимости периода).
     *
     * @return фактически списанная сумма (не больше доступного баланса)
     */
    @Transactional
    public BigDecimal chargeLandlordCancelPenalty(UUID landlordId, BigDecimal penalty,
                                                  UUID dealId, UUID rentalListingId, String title) {
        if (penalty == null || penalty.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        penalty = penalty.setScale(2, RoundingMode.HALF_UP);
        User u = userRepository.findById(landlordId).orElse(null);
        if (u == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal bal = nz(u.getBalanceRub());
        BigDecimal take = penalty.min(bal);
        if (take.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        u.setBalanceRub(bal.subtract(take));
        userRepository.save(u);
        walletLedgerService.record(landlordId, take, "DEBIT", "RENTAL_CANCEL_PENALTY",
                title != null ? title : "Удержание при отмене самовывоза арендатором", dealId, null, rentalListingId);
        return take;
    }

    /**
     * Семейное задание: списание заморозки/баланса родителя, выплата ребёнку (90%), начисление надликов (по целым рублям выплаты, мин. 1).
     */
    @Transactional
    public boolean settleChildTaskReward(UUID parentId, UUID childId, BigDecimal grossReward, UUID childTaskId) {
        if (grossReward == null || grossReward.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        grossReward = grossReward.setScale(2, RoundingMode.HALF_UP);
        BigDecimal fee = grossReward.multiply(new BigDecimal("0.10")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal toChildRub = grossReward.subtract(fee);
        User parent = userRepository.findById(parentId).orElse(null);
        User child = userRepository.findById(childId).orElse(null);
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

    private static int nzInt(Integer i) {
        return i != null ? i : 0;
    }

    /**
     * Штраф исполнителя → заказчику (компенсация) при отмене задания после начала поездки.
     * @return фактически списанная сумма (не больше доступного баланса исполнителя)
     */
    @Transactional
    public BigDecimal transferTaskCancelPenaltyToCustomer(UUID executorId, UUID customerId, BigDecimal penalty,
                                                          UUID dealId, UUID taskListingId, String title) {
        if (penalty == null || penalty.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        penalty = penalty.setScale(2, RoundingMode.HALF_UP);
        User executor = userRepository.findById(executorId).orElse(null);
        User customer = userRepository.findById(customerId).orElse(null);
        if (executor == null || customer == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal bal = nz(executor.getBalanceRub());
        BigDecimal take = penalty.min(bal);
        if (take.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        executor.setBalanceRub(bal.subtract(take));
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
        User customer = userRepository.findById(customerId).orElse(null);
        User executor = userRepository.findById(executorId).orElse(null);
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
}
