package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.WalletLedgerEntry;
import com.solvehelp.platform.repository.WalletLedgerEntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class WalletLedgerService {

    private final WalletLedgerEntryRepository walletLedgerEntryRepository;

    @Transactional
    public void record(UUID userId,
                       BigDecimal amount,
                       String direction,
                       String category,
                       String title,
                       UUID dealId,
                       UUID taskListingId) {
        record(userId, amount, direction, category, title, dealId, taskListingId, null);
    }

    @Transactional
    public void record(UUID userId,
                       BigDecimal amount,
                       String direction,
                       String category,
                       String title,
                       UUID dealId,
                       UUID taskListingId,
                       UUID rentalListingId) {
        if (userId == null || amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        WalletLedgerEntry e = WalletLedgerEntry.builder()
                .userId(userId)
                .amountRub(amount)
                .direction(direction)
                .category(category)
                .title(title != null ? title : "")
                .dealId(dealId)
                .taskListingId(taskListingId)
                .rentalListingId(rentalListingId)
                .build();
        walletLedgerEntryRepository.save(e);
    }
}
