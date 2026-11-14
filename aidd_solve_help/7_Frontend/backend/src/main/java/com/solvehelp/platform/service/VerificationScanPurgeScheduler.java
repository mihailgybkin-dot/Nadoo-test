package com.solvehelp.platform.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Раз в минуту удаляет сканы паспортов, у которых вышли сутки после одобрения. */
@Slf4j
@Component
@RequiredArgsConstructor
public class VerificationScanPurgeScheduler {

    private final AdminVerificationService adminVerificationService;

    @Scheduled(fixedDelay = 60_000)
    public void purgeExpiredScans() {
        try {
            int purged = adminVerificationService.purgeDue();
            if (purged > 0) {
                log.info("purged verification scans: {}", purged);
            }
        } catch (Exception e) {
            log.warn("verification scan purge failed: {}", e.getMessage());
        }
    }
}
