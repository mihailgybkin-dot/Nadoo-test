package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DepositPenaltyClaim;
import com.solvehelp.platform.payment.SberNominalAccountClient;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.DepositPenaltyClaimRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DepositPenaltyServiceTest {

    @Mock DepositPenaltyClaimRepository claimRepository;
    @Mock DealRepository dealRepository;
    @Mock DealEscrowRepository dealEscrowRepository;
    @Mock WalletService walletService;
    @Mock EscrowPaymentService escrowPaymentService;
    @Mock RentalCardPaymentService rentalCardPaymentService;
    @Mock SberNominalAccountClient sberClient;
    @Mock BeneficiaryService beneficiaryService;
    @Mock ChatService chatService;
    @Mock RentalListingRepository rentalListingRepository;
    @Mock ClientErrorReportService clientErrorReportService;
    @Mock DisciplineService disciplineService;

    @InjectMocks DepositPenaltyService service;

    private UUID dealId;
    private UUID landlordId;
    private UUID tenantId;
    private Deal deal;

    @BeforeEach
    void setUp() {
        dealId = UUID.randomUUID();
        landlordId = UUID.randomUUID();
        tenantId = UUID.randomUUID();
        deal = Deal.builder()
                .id(dealId)
                .dealType("rental")
                .status("return_requested")
                .landlordId(landlordId)
                .tenantId(tenantId)
                .escrowDepositRub(new BigDecimal("500.00"))
                .depositMethod("platform")
                .paymentRail(RentalCardPaymentService.RAIL_PAYGINE)
                .build();
    }

    @Test
    void openClaim_withoutPhotos_isRejected() {
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(claimRepository.existsByDealIdAndStatusIn(eq(dealId), any())).thenReturn(false);

        Optional<Map<String, Object>> result = service.openClaim(dealId, landlordId, Map.of(
                "amount_rub", "250"));

        assertTrue(result.isPresent());
        assertEquals("photos_required", result.get().get("error"));
        verify(claimRepository, never()).save(any());
    }

    @Test
    void openClaim_withPhotos_isSaved() {
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(claimRepository.existsByDealIdAndStatusIn(eq(dealId), any())).thenReturn(false);
        when(claimRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Optional<Map<String, Object>> result = service.openClaim(dealId, landlordId, Map.of(
                "amount_rub", "250",
                "evidence_urls", List.of("https://cdn.example/photo.jpg")));

        assertTrue(result.isPresent());
        assertEquals(Boolean.TRUE, result.get().get("ok"));
        verify(claimRepository).save(any(DepositPenaltyClaim.class));
    }

    @Test
    void acceptClaim_movesNoMoneyUntilReturnActSigned() {
        UUID claimId = UUID.randomUUID();
        DepositPenaltyClaim claim = DepositPenaltyClaim.builder()
                .id(claimId).dealId(dealId)
                .claimantUserId(landlordId).respondentUserId(tenantId)
                .claimedAmountRub(new BigDecimal("250.00"))
                .status("open").offerSide("landlord").reason("царапина на корпусе")
                .build();
        when(claimRepository.findById(claimId)).thenReturn(Optional.of(claim));
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(claimRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> result = service.acceptClaim(claimId, tenantId).orElseThrow();

        assertEquals(Boolean.TRUE, result.get("ok"));
        assertEquals("accepted", claim.getStatus());
        assertNull(claim.getResolvedAt());
        verifyNoInteractions(escrowPaymentService);
        verifyNoInteractions(walletService);
    }

    @Test
    void settleDepositOnReturn_partialAfterAccept_executesSplit() {
        UUID claimId = UUID.randomUUID();
        DepositPenaltyClaim accepted = DepositPenaltyClaim.builder()
                .id(claimId).dealId(dealId)
                .claimantUserId(landlordId).respondentUserId(tenantId)
                .claimedAmountRub(new BigDecimal("250.00"))
                .approvedAmountRub(new BigDecimal("250.00"))
                .status("accepted").offerSide("landlord").reason("царапина на корпусе")
                .build();
        when(claimRepository.findFirstByDealIdAndStatusInOrderByCreatedAtDesc(eq(dealId), any()))
                .thenReturn(Optional.of(accepted));
        when(claimRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(escrowPaymentService.payoutHeldNoCommission(eq(dealId), eq(landlordId), any(), anyString()))
                .thenReturn(true);
        when(escrowPaymentService.captureDepositTransferFee(eq(deal), any(), any())).thenReturn(true);
        when(escrowPaymentService.refundHeldEscrow(eq(dealId), any(), anyString(), anyString(), any()))
                .thenReturn(true);

        Optional<String> err = service.settleDepositOnReturn(deal, "partial");

        assertTrue(err.isEmpty());
        assertEquals("resolved", accepted.getStatus());
        verify(escrowPaymentService).payoutHeldNoCommission(eq(dealId), eq(landlordId),
                eq(new BigDecimal("250.00")), argThat(k -> k != null && k.endsWith("keep")));
        verify(escrowPaymentService).refundHeldEscrow(eq(dealId), eq(new BigDecimal("217.92")),
                eq("Возврат залога"), argThat(k -> k != null && k.endsWith("back")), eq("card"));
    }

    @Test
    void settleDepositOnReturn_paygineRefundFailure_doesNotCompleteSilently() {
        when(claimRepository.findByDealIdOrderByCreatedAtDesc(dealId)).thenReturn(List.of());
        when(escrowPaymentService.refundHeldEscrow(eq(dealId), any(), anyString(), anyString(), any()))
                .thenReturn(false);

        Optional<String> err = service.settleDepositOnReturn(deal, "full");

        assertTrue(err.isPresent());
        assertTrue(err.get().contains("арендатору"));
    }

    @Test
    void executeDepositSplit_keepFailure_isWrittenToAdminJournal() {
        UUID claimId = UUID.randomUUID();
        when(escrowPaymentService.payoutHeldNoCommission(eq(dealId), eq(landlordId), any(), anyString()))
                .thenReturn(false);
        when(escrowPaymentService.lastPaygineError()).thenReturn("SDPayOut failed");

        Optional<String> err = service.executeDepositSplit(deal, new BigDecimal("250.00"), claimId);

        assertTrue(err.isPresent());
        assertTrue(err.get().contains("арендодателю"));
        verify(clientErrorReportService).reportPaymentFailure(
                eq("deposit.split"),
                contains("арендодателю"),
                eq(landlordId),
                eq(dealId),
                eq("SDPayOut failed"));
        verify(escrowPaymentService, never()).refundHeldEscrow(any(), any(), anyString(), anyString());
    }

    @Test
    void executeDepositSplit_partial_paysLandlordThenRefundsTenant() {
        UUID claimId = UUID.randomUUID();
        when(escrowPaymentService.payoutHeldNoCommission(eq(dealId), eq(landlordId), any(), anyString()))
                .thenReturn(true);
        when(escrowPaymentService.captureDepositTransferFee(eq(deal), any(), any())).thenReturn(true);
        when(escrowPaymentService.refundHeldEscrow(eq(dealId), any(), anyString(), anyString(), any()))
                .thenReturn(true);

        Optional<String> err = service.executeDepositSplit(deal, new BigDecimal("250.00"), claimId);

        assertTrue(err.isEmpty());
        verify(escrowPaymentService).payoutHeldNoCommission(eq(dealId), eq(landlordId),
                eq(new BigDecimal("250.00")), argThat(k -> k != null && k.endsWith("keep")));
        verify(escrowPaymentService).refundHeldEscrow(eq(dealId), eq(new BigDecimal("217.92")),
                eq("Возврат залога"), argThat(k -> k != null && k.endsWith("back")), eq("card"));
        verify(walletService).recordPaygineDepositWithhold(eq(landlordId), eq(tenantId),
                eq(new BigDecimal("250.00")), eq(dealId), isNull());
        verify(walletService).recordPaygineDepositRefundToTenant(eq(tenantId),
                eq(new BigDecimal("217.92")), eq(dealId), isNull());
    }

    @Test
    void depositOutcome_partialResolvedClaim() {
        UUID claimId = UUID.randomUUID();
        deal.setStatus("completed");
        DepositPenaltyClaim claim = DepositPenaltyClaim.builder()
                .id(claimId).dealId(dealId)
                .claimantUserId(landlordId).respondentUserId(tenantId)
                .claimedAmountRub(new BigDecimal("300.00"))
                .approvedAmountRub(new BigDecimal("300.00"))
                .status("resolved")
                .resolvedAt(java.time.Instant.now())
                .build();
        when(claimRepository.findByDealIdOrderByCreatedAtDesc(dealId)).thenReturn(List.of(claim));

        Map<String, Object> out = service.depositOutcome(deal);

        assertEquals("partial_return", out.get("outcome"));
        assertEquals("300.00", out.get("withheld_rub"));
        assertEquals("200.00", out.get("refunded_rub"));
        assertEquals("500.00", out.get("deposit_rub"));
    }
}
