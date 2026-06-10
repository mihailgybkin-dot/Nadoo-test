package com.solvehelp.platform.service;

import com.solvehelp.platform.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
@RequiredArgsConstructor
public class CeoDashboardService {

    private final UserRepository userRepository;
    private final RentalListingRepository rentalListingRepository;
    private final TaskListingRepository taskListingRepository;
    private final DealRepository dealRepository;

    public Map<String, Object> getDashboard() {
        long users = userRepository.count();
        long rentals = rentalListingRepository.count();
        long tasks = taskListingRepository.count();
        long completed = dealRepository.findAll().stream()
                .filter(d -> "completed".equals(d.getStatus()))
                .count();
        return Map.of(
                "users_count", (int) users,
                "rental_listings_count", (int) rentals,
                "task_listings_count", (int) tasks,
                "completed_deals_count", (int) completed,
                "total_turnover", 0,
                "total_platform_commission", 0
        );
    }
}
