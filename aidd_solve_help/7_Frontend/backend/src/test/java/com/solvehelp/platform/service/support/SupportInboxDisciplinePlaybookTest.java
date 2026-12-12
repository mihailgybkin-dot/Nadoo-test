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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SupportInboxDisciplinePlaybookTest {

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
    private UUID executorId;
    private SupportIncident incident;
    private Deal deal;

    @BeforeEach
    void setUp() {
        adminId = UUID.randomUUID();
        incidentId = UUID.randomUUID();
        dealId = UUID.randomUUID();
        executorId = UUID.randomUUID();
        incident = SupportIncident.builder()
                .id(incidentId)
                .incidentType(SupportIncident.TYPE_TASK_TIMEOUT_REVIEW)
                .status(SupportIncident.STATUS_OPEN)
                .dealId(dealId)
                .title("timeout")
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        deal = Deal.builder()
                .id(dealId)
                .dealType("task")
                .executorId(executorId)
                .customerId(UUID.randomUUID())
                .taskListingId(UUID.randomUUID())
                .status("cancelled")
                .build();
        lenient().when(incidentRepository.findById(incidentId)).thenReturn(Optional.of(incident));
        lenient().when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        lenient().when(chatService.ensureDealPartyChat(any())).thenReturn(Optional.empty());
    }

    @Test
    void confirmExecNoshow_recordsStrike() {
        UserDisciplineEvent strike = UserDisciplineEvent.builder()
                .id(UUID.randomUUID())
                .userId(executorId)
                .eventType(UserDisciplineEvent.TYPE_STRIKE)
                .build();
        when(disciplineService.recordConfirmedStrike(
                eq(executorId), eq(UserDisciplineState.SCALE_TASK),
                eq(UserDisciplineEvent.ROLE_EXECUTOR),
                eq(UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED),
                anyString(), eq(dealId), any(), eq(adminId), anyString(), anyString()))
                .thenReturn(Optional.of(strike));
        when(disciplineService.blockedUntil(any(), any())).thenReturn(Optional.empty());
        when(disciplineService.snapshotForUser(executorId)).thenReturn(Map.of(
                "task", Map.of("month_count", 1, "blocked", false)));
        when(incidentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Optional<Map<String, Object>> result = service.adminPlaybook(
                adminId, incidentId, "confirm_exec_noshow",
                Map.of("comment", "неявка подтверждена"));

        assertTrue(result.isPresent());
        assertEquals(true, result.get().get("ok"));
        assertEquals(SupportIncident.STATUS_RESOLVED, incident.getStatus());
        verify(disciplineService).recordConfirmedStrike(
                eq(executorId), eq(UserDisciplineState.SCALE_TASK),
                eq(UserDisciplineEvent.ROLE_EXECUTOR),
                eq(UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED),
                anyString(), eq(dealId), any(), eq(adminId), anyString(), anyString());
    }

    @Test
    void confirmWithoutComment_rejected() {
        Optional<Map<String, Object>> result = service.adminPlaybook(
                adminId, incidentId, "confirm_exec_noshow", Map.of());

        assertTrue(result.isPresent());
        assertEquals(false, result.get().get("ok"));
        assertEquals("comment_required", result.get().get("error"));
        verify(disciplineService, never()).recordConfirmedStrike(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void confirmWrongIncidentType_rejected() {
        incident.setIncidentType(SupportIncident.TYPE_TASK_EXEC_CANCEL_REVIEW);
        Optional<Map<String, Object>> result = service.adminPlaybook(
                adminId, incidentId, "confirm_exec_noshow",
                Map.of("comment", "не тот тип"));
        assertEquals(false, result.orElseThrow().get("ok"));
        assertEquals("wrong_incident_type", result.get().get("error"));
        verify(disciplineService, never()).recordConfirmedStrike(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void overturn_requiresEventIdAndComment() {
        Optional<Map<String, Object>> missing = service.adminPlaybook(
                adminId, incidentId, "overturn_discipline", Map.of("comment", "ok"));
        assertEquals("event_id_required", missing.orElseThrow().get("error"));

        UUID eventId = UUID.randomUUID();
        when(disciplineService.overturnStrike(eventId, adminId, "tech fail"))
                .thenReturn(Optional.of(UserDisciplineEvent.builder()
                        .id(UUID.randomUUID())
                        .userId(executorId)
                        .eventType(UserDisciplineEvent.TYPE_OVERTURN)
                        .build()));

        Optional<Map<String, Object>> ok = service.adminPlaybook(
                adminId, incidentId, "overturn_discipline",
                Map.of("comment", "tech fail", "event_id", eventId.toString()));
        assertEquals(true, ok.orElseThrow().get("ok"));
    }
}
