package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.util.RentalDescriptionMeta;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Автопродление аренды: списание следующего часа / суток с доступного баланса арендатора.
 */
@Service
@RequiredArgsConstructor
public class RentalRenewalService {

    private final DealRepository dealRepository;
    private final RentalListingRepository rentalListingRepository;
    private final UserRepository userRepository;
    private final DemoWalletService demoWalletService;
    private final NotificationService notificationService;

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }

    @Transactional
    public void renewOne(UUID dealId) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !"rental".equals(d.getDealType()) || !"active".equals(d.getStatus())) {
            return;
        }
        if (d.getRentalNextChargeAt() == null || d.getRentalNextChargeAt().isAfter(Instant.now())) {
            return;
        }
        if (d.getTenantId() == null || d.getLandlordId() == null || d.getRentalListingId() == null) {
            return;
        }
        RentalListing listing = rentalListingRepository.findById(d.getRentalListingId()).orElse(null);
        if (listing == null) {
            return;
        }
        String desc = listing.getDescription() != null ? listing.getDescription() : "";
        String mode = d.getRentalPeriodMode() != null ? d.getRentalPeriodMode() : "daily";
        BigDecimal amount;
        Duration period;
        String periodLabel;
        if ("hourly".equals(mode)) {
            amount = RentalDescriptionMeta.hourlyRateRub(desc);
            period = Duration.ofHours(1);
            periodLabel = "1 час";
        } else {
            amount = nz(listing.getPricePerPeriod());
            period = Duration.ofHours(24);
            periodLabel = "1 сутки";
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            d.setRentalNextChargeAt(d.getRentalNextChargeAt().plus(period));
            dealRepository.save(d);
            return;
        }
        User tenant = userRepository.findById(d.getTenantId()).orElse(null);
        if (tenant == null) {
            return;
        }
        BigDecimal bal = nz(tenant.getBalanceRub());
        String shortTitle = listing.getTitle();
        if (bal.compareTo(amount) < 0) {
            notificationService.notifyRentalRenewalFailed(
                    d.getTenantId(), d.getLandlordId(), d.getId(), d.getRentalListingId(), amount, shortTitle);
            d.setRentalNextChargeAt(Instant.now().plus(Duration.ofHours(1)));
            dealRepository.save(d);
            return;
        }
        boolean ok = demoWalletService.transferRentRenewalFromBalance(
                d.getTenantId(), d.getLandlordId(), amount, d.getId(), d.getRentalListingId(),
                periodLabel, shortTitle);
        if (!ok) {
            notificationService.notifyRentalRenewalFailed(
                    d.getTenantId(), d.getLandlordId(), d.getId(), d.getRentalListingId(), amount, shortTitle);
            d.setRentalNextChargeAt(Instant.now().plus(Duration.ofHours(1)));
            dealRepository.save(d);
            return;
        }
        d.setRentalNextChargeAt(d.getRentalNextChargeAt().plus(period));
        dealRepository.save(d);
        notificationService.notifyRentalRenewalCharged(
                d.getTenantId(), d.getLandlordId(), d.getId(), d.getRentalListingId(),
                amount, periodLabel, shortTitle);
    }
}
