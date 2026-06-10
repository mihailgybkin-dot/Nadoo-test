package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.repository.DealRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class RentalRenewalScheduler {

    private final DealRepository dealRepository;
    private final RentalRenewalService rentalRenewalService;

    @Scheduled(fixedDelayString = "${app.rental.renewal.poll-ms:60000}")
    public void processDueRenewals() {
        List<Deal> due = dealRepository.findRentalActiveDueRenewal(Instant.now());
        for (Deal d : due) {
            try {
                rentalRenewalService.renewOne(d.getId());
            } catch (Exception e) {
                log.warn("rental renewal failed for deal {}: {}", d.getId(), e.getMessage());
            }
        }
    }
}
