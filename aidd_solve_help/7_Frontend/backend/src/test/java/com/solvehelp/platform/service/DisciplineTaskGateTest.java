package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserDisciplineState;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Блокировка TASK не должна путаться с RENTAL; API-gate через DisciplineService.
 */
@ExtendWith(MockitoExtension.class)
class DisciplineTaskGateTest {

    @Mock DisciplineService disciplineService;
    @Mock DealRepository dealRepository;
    @Mock UserRepository userRepository;
    @Mock VerificationLevelService verificationLevelService;
    @InjectMocks DealsService dealsService;

    @Test
    void createTaskDeal_blockedWhenTaskScaleBlocked() {
        UUID customerId = UUID.randomUUID();
        UUID listingId = UUID.randomUUID();
        UUID executorId = UUID.randomUUID();
        when(verificationLevelService.canRespondToListing(customerId)).thenReturn(true);
        when(disciplineService.isBlocked(customerId, UserDisciplineState.SCALE_TASK)).thenReturn(true);

        assertTrue(dealsService.createTaskDealWithExecutor(customerId, listingId, executorId).isEmpty());
        verify(disciplineService).isBlocked(customerId, UserDisciplineState.SCALE_TASK);
        verify(dealRepository, never()).save(any());
    }

    @Test
    void taskBlockReason_surfacesDisciplineUntil() {
        UUID userId = UUID.randomUUID();
        Instant until = Instant.parse("2026-04-01T00:00:00Z");
        when(userRepository.findById(userId)).thenReturn(Optional.of(adult(userId)));
        when(disciplineService.taskBlockReason(userId))
                .thenReturn(Optional.of("blocked until " + until));

        Optional<String> reason = dealsService.taskSelectionBlockReason(userId);
        assertTrue(reason.isPresent());
        assertTrue(reason.get().contains("blocked until"));
        verify(disciplineService, never()).isBlocked(eq(userId), eq(UserDisciplineState.SCALE_RENTAL));
    }

    @Test
    void taskSelectionBlock_ignoresRentalScale() {
        UUID userId = UUID.randomUUID();
        when(userRepository.findById(userId)).thenReturn(Optional.of(adult(userId)));
        when(disciplineService.taskBlockReason(userId)).thenReturn(Optional.empty());
        when(dealRepository.findByExecutorId(userId)).thenReturn(List.of());

        assertTrue(dealsService.taskSelectionBlockReason(userId).isEmpty());
    }

    private static User adult(UUID id) {
        return User.builder().id(id).dateOfBirth(LocalDate.of(1990, 1, 1)).build();
    }
}
