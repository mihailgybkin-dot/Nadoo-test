package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Каталог аренды показывает только {@code listing_status=open}.
 * Пока есть бронь/активная сделка — объявление в {@code active} (как задания).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RentalListingAvailabilityService implements ApplicationRunner {

    /** Каталог прячем только после реальной оплаты/активной аренды — не на черновике оплаты. */
    static final List<String> BLOCKING_DEAL_STATUSES = List.of(
            "active", "return_requested");

    private final RentalListingRepository rentalListingRepository;
    private final DealRepository dealRepository;

    /** Снять с главной/карты на время брони или аренды. */
    @Transactional
    public void markBooked(UUID listingId) {
        if (listingId == null) {
            return;
        }
        rentalListingRepository.findById(listingId).ifPresent(r -> {
            String st = r.getListingStatus() != null ? r.getListingStatus() : "open";
            if ("open".equals(st)) {
                r.setListingStatus("active");
                r.setArchivedReason(null);
                rentalListingRepository.save(r);
                log.info("Rental listing {} marked active (hidden from catalog)", listingId);
            }
        });
    }

    /** Вернуть в каталог, если больше нет блокирующей сделки. */
    @Transactional
    public void reopenIfIdle(UUID listingId) {
        if (listingId == null) {
            return;
        }
        if (dealRepository.existsByRentalListingIdAndStatusIn(listingId, BLOCKING_DEAL_STATUSES)) {
            return;
        }
        rentalListingRepository.findById(listingId).ifPresent(r -> {
            String st = r.getListingStatus() != null ? r.getListingStatus() : "open";
            if ("active".equals(st)) {
                r.setListingStatus("open");
                r.setArchivedReason(null);
                rentalListingRepository.save(r);
                log.info("Rental listing {} reopened in catalog", listingId);
            }
        });
    }

    /** Разово починить open-объявления, у которых уже есть блокирующая сделка. */
    @Transactional
    public int repairBookedStillOpen() {
        int n = 0;
        for (RentalListing r : rentalListingRepository.findAll()) {
            if (r == null || r.getId() == null) {
                continue;
            }
            String st = r.getListingStatus() != null ? r.getListingStatus() : "open";
            if (!"open".equals(st)) {
                continue;
            }
            if (dealRepository.existsByRentalListingIdAndStatusIn(r.getId(), BLOCKING_DEAL_STATUSES)) {
                r.setListingStatus("active");
                r.setArchivedReason(null);
                rentalListingRepository.save(r);
                n++;
            }
        }
        if (n > 0) {
            log.warn("Repaired {} rental listings still open while booked/active", n);
        }
        return n;
    }

    /**
     * Фантомы карусели: несколько open с одним owner+title+точкой (повторные republish).
     * Оставляем самое новое, остальные — archived/cancelled.
     */
    @Transactional
    public int collapseOpenDuplicateRentals() {
        List<RentalListing> open = rentalListingRepository.findAll().stream()
                .filter(r -> r != null && r.getId() != null && "open".equals(r.getListingStatus()))
                .filter(r -> r.getOwnerId() != null && r.getTitle() != null && !r.getTitle().isBlank())
                .filter(r -> r.getLatitude() != null && r.getLongitude() != null)
                .toList();
        java.util.Map<String, RentalListing> newestByKey = new java.util.HashMap<>();
        for (RentalListing r : open) {
            String key = r.getOwnerId() + "|" + r.getTitle().trim().toLowerCase(java.util.Locale.ROOT)
                    + "|" + r.getLatitude().setScale(4, java.math.RoundingMode.HALF_UP)
                    + "|" + r.getLongitude().setScale(4, java.math.RoundingMode.HALF_UP);
            RentalListing prev = newestByKey.get(key);
            if (prev == null) {
                newestByKey.put(key, r);
                continue;
            }
            java.time.Instant a = r.getCreatedAt() != null ? r.getCreatedAt() : java.time.Instant.EPOCH;
            java.time.Instant b = prev.getCreatedAt() != null ? prev.getCreatedAt() : java.time.Instant.EPOCH;
            if (a.isAfter(b)) {
                newestByKey.put(key, r);
            }
        }
        int n = 0;
        for (RentalListing r : open) {
            String key = r.getOwnerId() + "|" + r.getTitle().trim().toLowerCase(java.util.Locale.ROOT)
                    + "|" + r.getLatitude().setScale(4, java.math.RoundingMode.HALF_UP)
                    + "|" + r.getLongitude().setScale(4, java.math.RoundingMode.HALF_UP);
            RentalListing keep = newestByKey.get(key);
            if (keep == null || keep.getId().equals(r.getId())) {
                continue;
            }
            if (dealRepository.existsByRentalListingIdAndStatusIn(r.getId(), BLOCKING_DEAL_STATUSES)) {
                continue;
            }
            r.setListingStatus("archived");
            r.setArchivedReason("cancelled");
            rentalListingRepository.save(r);
            n++;
        }
        if (n > 0) {
            log.warn("Collapsed {} duplicate open rental listings (republish phantoms)", n);
        }
        return n;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            repairBookedStillOpen();
            collapseOpenDuplicateRentals();
        } catch (Exception e) {
            log.warn("rental listing availability repair failed: {}", e.getMessage());
        }
    }
}
