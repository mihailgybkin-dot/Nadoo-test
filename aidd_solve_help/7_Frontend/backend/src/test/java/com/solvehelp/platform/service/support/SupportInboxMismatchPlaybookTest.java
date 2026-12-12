package com.solvehelp.platform.service.support;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.SupportIncident;
import com.solvehelp.platform.domain.UserDisciplineEvent;
import com.solvehelp.platform.domain.UserDisciplineState;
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

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SupportInboxMismatchPlaybookTest {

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
    private UUID customerId;
    private SupportIncident incident;
    private Deal deal;

    @BeforeEach
    void setUp() {
        adminId = UUID.randomUUID();
        incidentId = UUID.randomUUID();
        dealId = UUID.randomUUID();
        customerId = UUID.randomUUID();
        incident = SupportIncident.builder()
                .id(incidentId)
                .incidentType(SupportIncident.TYPE_TASK_MISMATCH_REVIEW)
                .status(SupportIncident.STATUS_OPEN)
                .dealId(dealId)
                .title("mismatch")
                .moneyStatus(SupportIncident.MONEY_PENDING)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        deal = Deal.builder()
                .id(dealId)
                .dealType("task")
                .customerId(customerId)
                .executorId(UUID.randomUUID())
                .taskListingId(UUID.randomUUID())
                .status("dispute")
                .build();
        lenient().when(incidentRepository.findById(incidentId)).thenReturn(Optional.of(incident));
        lenient().when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        lenient().when(chatService.ensureDealPartyChat(any())).thenReturn(Optional.empty());
        lenient().when(incidentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void confirmMismatch_recordsStrikeAndAttemptsMoney() {
        when(dealsService.applyConfirmedMismatchMoney(dealId)).thenReturn(Map.of(
                "money_status", SupportIncident.MONEY_BLOCKED_HOLD,
                "money_detail", "AUTHORIZED"));
        UserDisciplineEvent strike = UserDisciplineEvent.builder()
                .id(UUID.randomUUID())
                .userId(customerId)
                .eventType(UserDisciplineEvent.TYPE_STRIKE)
                .build();
        when(disciplineService.recordConfirmedStrike(
                eq(customerId), eq(UserDisciplineState.SCALE_TASK),
                eq(UserDisciplineEvent.ROLE_CUSTOMER),
                eq(UserDisciplineEvent.REASON_MISMATCH_CONFIRMED),
                anyString(), eq(dealId), any(), eq(adminId), anyString(), anyString()))
                .thenReturn(Optional.of(strike));
        when(disciplineService.snapshotForUser(customerId)).thenReturn(Map.of(
                "task", Map.of("month_count", 1, "blocked", false)));

        Optional<Map<String, Object>> result = service.adminPlaybook(
                adminId, incidentId, "confirm_mismatch",
                Map.of("comment", "объём не совпал"));

        assertTrue(result.isPresent());
        assertEquals(true, result.get().get("ok"));
        assertEquals(SupportIncident.MONEY_BLOCKED_HOLD, result.get().get("money_status"));
        assertEquals(true, result.get().get("incident_left_open"));
        assertEquals(SupportIncident.STATUS_IN_PROGRESS, incident.getStatus());
        assertEquals(strike.getId(), incident.getDisciplineEventId());
        assertEquals("dispute", deal.getStatus());
        verify(dealsService).applyConfirmedMismatchMoney(dealId);
    }

    @Test
    void confirmMismatch_moneyIdempotentOnSecondCall() {
        incident.setMoneyStatus(SupportIncident.MONEY_BLOCKED_HOLD);
        incident.setMoneyDetail("already");
        incident.setMoneyOpKey("mismatch-money:" + incidentId);
        UserDisciplineEvent strike = UserDisciplineEvent.builder()
                .id(UUID.randomUUID())
                .userId(customerId)
                .eventType(UserDisciplineEvent.TYPE_STRIKE)
                .build();
        when(disciplineService.recordConfirmedStrike(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Optional.of(strike));
        when(disciplineService.snapshotForUser(customerId)).thenReturn(Map.of(
                "task", Map.of("month_count", 1)));

        Optional<Map<String, Object>> second = service.adminPlaybook(
                adminId, incidentId, "confirm_mismatch", Map.of("comment", "again"));

        verify(dealsService, never()).applyConfirmedMismatchMoney(any());
        assertEquals(SupportIncident.MONEY_BLOCKED_HOLD, second.orElseThrow().get("money_status"));
        assertEquals(true, second.get().get("incident_left_open"));
        assertEquals("dispute", deal.getStatus());
    }

    @Test
    void rejectMismatch_keepsHoldWithoutStrike() {
        when(dealsService.rejectTaskMismatchKeepHold(dealId)).thenReturn(Optional.of(deal));

        Optional<Map<String, Object>> result = service.adminPlaybook(
                adminId, incidentId, "reject_mismatch",
                Map.of("comment", "описание ок"));

        assertEquals(true, result.orElseThrow().get("ok"));
        verify(disciplineService, never()).recordConfirmedStrike(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(dealsService).rejectTaskMismatchKeepHold(dealId);
        assertEquals(SupportIncident.STATUS_RESOLVED, incident.getStatus());
    }

    @Test
    void needsInfo_setsStatus() {
        Optional<Map<String, Object>> result = service.adminPlaybook(
                adminId, incidentId, "needs_info",
                Map.of("comment", "нужны фото мешков"));

        assertEquals(true, result.orElseThrow().get("ok"));
        assertEquals(SupportIncident.STATUS_NEEDS_INFO, incident.getStatus());
    }
}
