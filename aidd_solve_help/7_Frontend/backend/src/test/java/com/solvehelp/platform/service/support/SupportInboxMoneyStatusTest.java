package com.solvehelp.platform.service.support;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.SupportIncident;
import com.solvehelp.platform.repository.ChatMessageRepository;
import com.solvehelp.platform.repository.DealChatRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.DepositPenaltyClaimRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.SupportIncidentRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserDisciplineEventRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.service.AdminAuditService;
import com.solvehelp.platform.service.AdminDealsService;
import com.solvehelp.platform.service.AdminUsersService;
import com.solvehelp.platform.service.ChatService;
import com.solvehelp.platform.service.DealsService;
import com.solvehelp.platform.service.DepositPenaltyService;
import com.solvehelp.platform.service.DisciplineService;
import com.solvehelp.platform.service.EscrowPaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SupportInboxMoneyStatusTest {

    @Mock SupportIncidentRepository incidentRepository;
    @Mock DealRepository dealRepository;
    @Mock DealChatRepository dealChatRepository;
    @Mock DepositPenaltyClaimRepository claimRepository;
    @Mock ChatMessageRepository chatMessageRepository;
    @Mock UserRepository userRepository;
    @Mock RentalListingRepository rentalListingRepository;
    @Mock TaskListingRepository taskListingRepository;
    @Mock ChatService chatService;
    @Mock AdminDealsService adminDealsService;
    @Mock DepositPenaltyService depositPenaltyService;
    @Mock AdminUsersService adminUsersService;
    @Mock AdminAuditService adminAuditService;
    @Mock DisciplineService disciplineService;
    @Mock DealsService dealsService;
    @Mock UserDisciplineEventRepository disciplineEventRepository;
    @Mock EscrowPaymentService escrowPaymentService;

    @InjectMocks SupportInboxService service;

    private UUID adminId;
    private UUID incidentId;
    private UUID dealId;
    private SupportIncident incident;
    private Deal deal;

    @BeforeEach
    void setUp() {
        adminId = UUID.randomUUID();
        incidentId = UUID.randomUUID();
        dealId = UUID.randomUUID();
        incident = SupportIncident.builder()
                .id(incidentId)
                .incidentType(SupportIncident.TYPE_TASK_CUST_CANCEL_REVIEW)
                .status(SupportIncident.STATUS_OPEN)
                .dealId(dealId)
                .title("cust cancel")
                .moneyStatus(SupportIncident.MONEY_PENDING)
                .moneyDetail("await settle")
                .moneyOpKey("op1")
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        deal = Deal.builder()
                .id(dealId)
                .dealType("task")
                .status("cancelled")
                .taskCancelPenaltyRub(new BigDecimal("100.00"))
                .build();
        lenient().when(incidentRepository.findById(incidentId)).thenReturn(Optional.of(incident));
        lenient().when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        lenient().when(chatService.ensureDealPartyChat(any())).thenReturn(Optional.empty());
        lenient().when(incidentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void reconcile_promotesPendingWhenEscrowClosed() {
        when(escrowPaymentService.escrowStatusOf(dealId)).thenReturn(Optional.of("refunded"));
        when(escrowPaymentService.dealHasOpenFinancialObligation(dealId)).thenReturn(false);

        Optional<Map<String, Object>> result = service.adminPlaybook(
                adminId, incidentId, "reconcile_money_status", Map.of());

        assertEquals(true, result.orElseThrow().get("ok"));
        assertEquals(true, result.get().get("changed"));
        assertEquals(SupportIncident.MONEY_SUCCEEDED, incident.getMoneyStatus());
    }

    @Test
    void reconcile_keepsPendingWhenEscrowStillOpen() {
        when(escrowPaymentService.escrowStatusOf(dealId)).thenReturn(Optional.of("held"));
        when(escrowPaymentService.dealHasOpenFinancialObligation(dealId)).thenReturn(true);

        Optional<Map<String, Object>> result = service.adminPlaybook(
                adminId, incidentId, "reconcile_money_status", Map.of());

        assertEquals(true, result.orElseThrow().get("ok"));
        assertEquals(false, result.get().get("changed"));
        assertEquals(SupportIncident.MONEY_PENDING, incident.getMoneyStatus());
    }

    @Test
    void setMoneyStatus_requiresCommentAndWritesAudit() {
        Optional<Map<String, Object>> bad = service.adminPlaybook(
                adminId, incidentId, "set_money_status",
                Map.of("money_status", "succeeded"));
        assertEquals("comment_required", bad.orElseThrow().get("error"));

        Optional<Map<String, Object>> ok = service.adminPlaybook(
                adminId, incidentId, "set_money_status",
                Map.of("money_status", "succeeded", "comment", "проверил кабинет B2P"));
        assertEquals(true, ok.orElseThrow().get("ok"));
        assertEquals(SupportIncident.MONEY_SUCCEEDED, incident.getMoneyStatus());
        verify(adminAuditService).log(eq(adminId), eq("inbox_set_money_status"),
                eq(dealId), any(), isNull(), eq("проверил кабинет B2P"), anyString());
    }
}
