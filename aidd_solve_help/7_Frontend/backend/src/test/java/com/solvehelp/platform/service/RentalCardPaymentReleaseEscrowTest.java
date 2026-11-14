package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.payment.PaymentProvider;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RentalCardPaymentReleaseEscrowTest {

    @Mock DealRepository dealRepository;
    @Mock UserRepository userRepository;
    @Mock PaymentProvider paymentProvider;
    @Mock WalletService walletService;
    @Mock CardPaymentsService cardPaymentsService;
    @Mock NotificationService notificationService;
    @Mock PlatformFinanceProperties financeProperties;
    @Mock EscrowPaymentService escrowPaymentService;

    @InjectMocks RentalCardPaymentService service;

    @Test
    void releaseBlockingPendingBookingsCancelsOwnPendingEscrow() {
        UUID listingId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        Deal own = new Deal();
        own.setId(UUID.randomUUID());
        own.setDealType("rental");
        own.setStatus("pending_escrow");
        own.setTenantId(tenantId);
        own.setRentalListingId(listingId);
        own.setStartedAt(Instant.now());

        when(dealRepository.findByRentalListingIdAndStatusIn(eq(listingId), any()))
                .thenReturn(List.of(own));
        when(escrowPaymentService.cancelUnpaidPendingEscrow(eq(own), anyString())).thenReturn(true);

        service.releaseBlockingPendingBookings(listingId, tenantId);

        verify(escrowPaymentService).cancelUnpaidPendingEscrow(eq(own), eq("Повторная попытка бронирования"));
    }

    @Test
    void releaseBlockingPendingBookingsKeepsRecentOtherPendingEscrow() {
        UUID listingId = UUID.randomUUID();
        Deal other = new Deal();
        other.setId(UUID.randomUUID());
        other.setDealType("rental");
        other.setStatus("pending_escrow");
        other.setTenantId(UUID.randomUUID());
        other.setRentalListingId(listingId);
        other.setStartedAt(Instant.now());

        when(dealRepository.findByRentalListingIdAndStatusIn(eq(listingId), any()))
                .thenReturn(List.of(other));

        service.releaseBlockingPendingBookings(listingId, UUID.randomUUID());

        verify(escrowPaymentService, never()).cancelUnpaidPendingEscrow(any(), anyString());
    }
}
