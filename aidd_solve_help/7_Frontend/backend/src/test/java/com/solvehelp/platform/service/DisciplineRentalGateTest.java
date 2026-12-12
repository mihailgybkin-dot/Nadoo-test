package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserDisciplineState;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * RENTAL gates: tenant book + landlord accept (no new bookings on blocked landlord).
 */
@ExtendWith(MockitoExtension.class)
class DisciplineRentalGateTest {

    @Mock DisciplineService disciplineService;
    @Mock DealRepository dealRepository;
    @Mock RentalListingRepository rentalListingRepository;
    @Mock UserRepository userRepository;
    @Mock VerificationLevelService verificationLevelService;
    @Mock RentalCardPaymentService rentalCardPaymentService;
    @InjectMocks DealsService dealsService;

    @Test
    void createRentalDeal_blocksTenantWhenRentalScaleBlocked() {
        UUID tenantId = UUID.randomUUID();
        UUID listingId = UUID.randomUUID();
        when(userRepository.findById(tenantId)).thenReturn(Optional.of(adult(tenantId)));
        when(verificationLevelService.canRespondToListing(tenantId)).thenReturn(true);
        when(disciplineService.rentalBlockReason(tenantId))
                .thenReturn(Optional.of("tenant blocked until X"));

        var result = dealsService.createDealDetailed(tenantId, "rental", listingId, Map.of());
        assertFalse(result.isOk());
        assertEquals(DisciplineService.ERR_DISCIPLINE_BLOCKED, result.error());
        verify(dealRepository, never()).save(any());
    }

    @Test
    void createRentalDeal_blocksWhenLandlordRentalScaleBlocked() {
        UUID tenantId = UUID.randomUUID();
        UUID landlordId = UUID.randomUUID();
        UUID listingId = UUID.randomUUID();
        when(userRepository.findById(tenantId)).thenReturn(Optional.of(adult(tenantId)));
        when(verificationLevelService.canRespondToListing(tenantId)).thenReturn(true);
        when(disciplineService.rentalBlockReason(tenantId)).thenReturn(Optional.empty());
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(
                RentalListing.builder()
                        .id(listingId)
                        .ownerId(landlordId)
                        .title("bike")
                        .pricePerPeriod(new BigDecimal("100.00"))
                        .listingStatus("open")
                        .build()));
        when(disciplineService.rentalBlockReason(landlordId))
                .thenReturn(Optional.of("landlord blocked"));

        var result = dealsService.createDealDetailed(tenantId, "rental", listingId, Map.of());
        assertFalse(result.isOk());
        assertEquals(DisciplineService.ERR_DISCIPLINE_BLOCKED, result.error());
        assertTrue(result.message().contains("Арендодатель"));
        verify(dealRepository, never()).save(any());
        verify(disciplineService, never()).isBlocked(eq(tenantId), eq(UserDisciplineState.SCALE_TASK));
    }

    private static User adult(UUID id) {
        return User.builder().id(id).dateOfBirth(LocalDate.of(1990, 1, 1)).build();
    }
}
