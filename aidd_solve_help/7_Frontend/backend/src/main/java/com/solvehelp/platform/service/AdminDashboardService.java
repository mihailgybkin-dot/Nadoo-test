package com.solvehelp.platform.service;

import com.solvehelp.platform.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AdminDashboardService {

    private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");

    private final UserRepository userRepository;
    private final RentalListingRepository rentalListingRepository;
    private final TaskListingRepository taskListingRepository;
    private final DealRepository dealRepository;
    private final VerificationDocumentRepository verificationDocumentRepository;
    private final WalletPayoutRequestRepository walletPayoutRequestRepository;
    private final PlatformMetricsService platformMetricsService;

    public Map<String, Object> getDashboard() {
        ZonedDateTime now = ZonedDateTime.now(MOSCOW);
        Instant todayStart = now.truncatedTo(ChronoUnit.DAYS).toInstant();
        Instant weekStart = now.minusDays(7).truncatedTo(ChronoUnit.DAYS).toInstant();

        long usersTotal = userRepository.count();
        long registrationsToday = userRepository.countByRegisteredAtGreaterThanEqual(todayStart);
        long registrationsWeek = userRepository.countByRegisteredAtGreaterThanEqual(weekStart);
        long rentals = rentalListingRepository.count();
        long tasks = taskListingRepository.count();
        long dealsActive = dealRepository.findAll().stream()
                .filter(d -> "active".equals(d.getStatus()) || "draft".equals(d.getStatus())
                        || "pending_payment".equals(d.getStatus()) || "pending_escrow".equals(d.getStatus())
                        || "pending_confirmation".equals(d.getStatus()))
                .count();
        long dealsCompleted = dealRepository.countByStatus("completed");
        long dealsCancelled = dealRepository.countByStatus("cancelled");
        long verificationPending = verificationDocumentRepository.countByStatus("pending");
        long listingsPending = rentalListingRepository.countByModerationStatus("pending")
                + taskListingRepository.countByModerationStatus("pending");
        long payoutsPending = walletPayoutRequestRepository.findByStatusOrderByCreatedAtAsc("pending").size();
        long usersSuspended = userRepository.countByAccountStatus("suspended");

        BigDecimal turnover = platformMetricsService.grossTurnover();
        BigDecimal commission = platformMetricsService.platformCommission();
        Instant metricsCutoff = platformMetricsService.metricsCutoffOrNull();

        Map<String, Object> m = new HashMap<>();
        m.put("users_count", (int) usersTotal);
        m.put("registrations_today", (int) registrationsToday);
        m.put("registrations_7d", (int) registrationsWeek);
        m.put("rental_listings_count", (int) rentals);
        m.put("task_listings_count", (int) tasks);
        m.put("deals_active_count", (int) dealsActive);
        m.put("completed_deals_count", (int) dealsCompleted);
        m.put("cancelled_deals_count", (int) dealsCancelled);
        m.put("verification_pending_count", (int) verificationPending);
        m.put("listings_pending_count", (int) listingsPending);
        m.put("payouts_pending_count", (int) payoutsPending);
        m.put("users_suspended_count", (int) usersSuspended);
        m.put("total_turnover", turnover.setScale(0, RoundingMode.HALF_UP).intValue());
        m.put("total_platform_commission", commission.setScale(0, RoundingMode.HALF_UP).intValue());
        if (metricsCutoff != null) {
            m.put("metrics_cutoff_at", metricsCutoff.toString());
        }
        return m;
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }
}
