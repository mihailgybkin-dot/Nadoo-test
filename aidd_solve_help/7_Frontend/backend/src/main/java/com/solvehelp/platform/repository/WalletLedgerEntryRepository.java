package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.WalletLedgerEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface WalletLedgerEntryRepository extends JpaRepository<WalletLedgerEntry, UUID> {

    List<WalletLedgerEntry> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<WalletLedgerEntry> findByDealIdOrderByCreatedAtAsc(UUID dealId);

    /** Идемпотентность одношаговых операций по сделке: проводка уже записана? */
    boolean existsByDealIdAndCategory(UUID dealId, String category);

    @Query("SELECT COALESCE(SUM(e.amountRub), 0) FROM WalletLedgerEntry e WHERE e.userId = :uid "
            + "AND e.direction = 'CREDIT' AND e.createdAt >= :from AND e.createdAt < :to "
            + "AND (e.category IN ("
            + "'RENTAL_EARN_RENT','RENTAL_EARN_DELIVERY','RENTAL_RENEWAL_EARN','TASK_EARN',"
            + "'RENTAL_BUYOUT_IN','RENTAL_DEPOSIT_CLAIM'"
            + ") OR e.category LIKE 'RENTAL_DEPOSIT_COMPENSATION%')")
    BigDecimal sumEarningsInRange(@Param("uid") UUID userId, @Param("from") Instant from, @Param("to") Instant to);

    @Query("SELECT COALESCE(SUM(e.amountRub), 0) FROM WalletLedgerEntry e WHERE e.userId = :uid "
            + "AND e.direction = 'CREDIT' "
            + "AND (e.category IN ("
            + "'RENTAL_EARN_RENT','RENTAL_EARN_DELIVERY','RENTAL_RENEWAL_EARN','TASK_EARN',"
            + "'RENTAL_BUYOUT_IN','RENTAL_DEPOSIT_CLAIM'"
            + ") OR e.category LIKE 'RENTAL_DEPOSIT_COMPENSATION%')")
    BigDecimal sumEarningsAllTime(@Param("uid") UUID userId);

    @Query("SELECT COALESCE(SUM(e.amountRub), 0) FROM WalletLedgerEntry e WHERE e.userId = :uid "
            + "AND e.direction = 'CREDIT' AND e.createdAt >= :from AND e.createdAt < :to")
    BigDecimal sumCreditInRange(@Param("uid") UUID userId, @Param("from") Instant from, @Param("to") Instant to);

    @Query("SELECT COALESCE(SUM(e.amountRub), 0) FROM WalletLedgerEntry e WHERE e.userId = :uid "
            + "AND e.direction = 'DEBIT' AND e.createdAt >= :from AND e.createdAt < :to")
    BigDecimal sumDebitInRange(@Param("uid") UUID userId, @Param("from") Instant from, @Param("to") Instant to);

    @Query("SELECT COALESCE(SUM(e.amountRub), 0) FROM WalletLedgerEntry e WHERE e.category = 'SERVICE_FEE' AND e.direction = 'DEBIT'")
    BigDecimal sumPlatformCommission();

    @Query("SELECT COALESCE(SUM(e.amountRub), 0) FROM WalletLedgerEntry e WHERE e.category = 'SERVICE_FEE' AND e.direction = 'DEBIT' "
            + "AND e.createdAt >= :from")
    BigDecimal sumPlatformCommissionSince(@Param("from") Instant from);

    @Query("SELECT COALESCE(SUM(e.amountRub), 0) FROM WalletLedgerEntry e WHERE e.direction = 'DEBIT' "
            + "AND e.category IN ('TASK_ESCROW_FREEZE', 'RENTAL_FREEZE_DEPOSIT', 'RENTAL_FREEZE_RENT', "
            + "'RENTAL_FREEZE_DELIVERY', 'RENTAL_RENEWAL_PAY', 'RENTAL_BUYOUT', 'TASK_PAY_OUT')")
    BigDecimal sumGrossTurnover();

    @Query("SELECT COALESCE(SUM(e.amountRub), 0) FROM WalletLedgerEntry e WHERE e.direction = 'DEBIT' "
            + "AND e.category IN ('TASK_ESCROW_FREEZE', 'RENTAL_FREEZE_DEPOSIT', 'RENTAL_FREEZE_RENT', "
            + "'RENTAL_FREEZE_DELIVERY', 'RENTAL_RENEWAL_PAY', 'RENTAL_BUYOUT', 'TASK_PAY_OUT') "
            + "AND e.createdAt >= :from")
    BigDecimal sumGrossTurnoverSince(@Param("from") Instant from);
}
