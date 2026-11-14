package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.repository.DealRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class RentalRenewalScheduler {

    private final DealRepository dealRepository;
    private final RentalRenewalService rentalRenewalService;

    @Scheduled(fixedDelayString = "${app.rental.renewal.poll-ms:60000}")
    public void processDueRenewals() {
        Set<UUID> ids = new LinkedHashSet<>();
        for (Deal d : dealRepository.findRentalActiveDueRenewal(Instant.now())) {
            if (d.getId() != null) {
                ids.add(d.getId());
            }
        }
        for (Deal d : dealRepository.findRentalActiveAwaitingFirstPeriod()) {
            if (d.getId() != null) {
                ids.add(d.getId());
            }
        }
        for (UUID id : ids) {
            try {
                rentalRenewalService.renewOne(id);
            } catch (Exception e) {
                log.warn("rental period charge failed for deal {}: {}", id, e.getMessage());
            }
        }
    }
}
