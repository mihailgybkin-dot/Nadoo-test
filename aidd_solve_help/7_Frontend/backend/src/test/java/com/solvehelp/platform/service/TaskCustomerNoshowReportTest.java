package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.SupportIncident;
import com.solvehelp.platform.repository.SupportIncidentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TaskCustomerNoshowReportTest {

    @Mock SupportIncidentRepository supportIncidentRepository;

    DealsService dealsService;

    @BeforeEach
    void setUp() {
        try {
            var ctor = DealsService.class.getDeclaredConstructors()[0];
            Object[] args = new Object[ctor.getParameterCount()];
            dealsService = (DealsService) ctor.newInstance(args);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        ReflectionTestUtils.setField(dealsService, "supportIncidentRepository", supportIncidentRepository);
        ReflectionTestUtils.setField(dealsService, "dealRepository",
                mock(com.solvehelp.platform.repository.DealRepository.class));
    }

    @Test
    void reportCustomerNoshow_createsIncidentOnce() {
        UUID dealId = UUID.randomUUID();
        UUID executorId = UUID.randomUUID();
        Deal d = Deal.builder()
                .id(dealId)
                .dealType("task")
                .status("active")
                .executorId(executorId)
                .customerId(UUID.randomUUID())
                .taskExecutorReportedArrivalAt(Instant.now())
                .build();
        var dealRepo = (com.solvehelp.platform.repository.DealRepository)
                ReflectionTestUtils.getField(dealsService, "dealRepository");
        when(dealRepo.findById(dealId)).thenReturn(Optional.of(d));
        when(supportIncidentRepository.findFirstByDealIdAndIncidentTypeAndStatusInOrderByCreatedAtDesc(
                eq(dealId), eq(SupportIncident.TYPE_TASK_CUST_NOSHOW_REVIEW), anyList()))
                .thenReturn(Optional.empty());
        when(supportIncidentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Optional<DealsService.TaskCustomerNoshowReport> first =
                dealsService.reportTaskCustomerNoShow(dealId, executorId, "нет на месте");
        assertTrue(first.isPresent());
        assertTrue(first.get().incidentCreated());

        ArgumentCaptor<SupportIncident> cap = ArgumentCaptor.forClass(SupportIncident.class);
        verify(supportIncidentRepository).save(cap.capture());
        assertEquals(SupportIncident.TYPE_TASK_CUST_NOSHOW_REVIEW, cap.getValue().getIncidentType());
        assertEquals(SupportIncident.MONEY_PENDING, cap.getValue().getMoneyStatus());
    }

    @Test
    void reportCustomerNoshow_idempotentWhenOpenExists() {
        UUID dealId = UUID.randomUUID();
        UUID executorId = UUID.randomUUID();
        Deal d = Deal.builder()
                .id(dealId)
                .dealType("task")
                .status("active")
                .executorId(executorId)
                .customerId(UUID.randomUUID())
                .taskExecutorReportedArrivalAt(Instant.now())
                .build();
        var dealRepo = (com.solvehelp.platform.repository.DealRepository)
                ReflectionTestUtils.getField(dealsService, "dealRepository");
        when(dealRepo.findById(dealId)).thenReturn(Optional.of(d));
        when(supportIncidentRepository.findFirstByDealIdAndIncidentTypeAndStatusInOrderByCreatedAtDesc(
                eq(dealId), eq(SupportIncident.TYPE_TASK_CUST_NOSHOW_REVIEW), anyList()))
                .thenReturn(Optional.of(SupportIncident.builder()
                        .id(UUID.randomUUID())
                        .incidentType(SupportIncident.TYPE_TASK_CUST_NOSHOW_REVIEW)
                        .status(SupportIncident.STATUS_OPEN)
                        .title("exists")
                        .dealId(dealId)
                        .build()));

        Optional<DealsService.TaskCustomerNoshowReport> second =
                dealsService.reportTaskCustomerNoShow(dealId, executorId, "повтор");
        assertTrue(second.isPresent());
        assertFalse(second.get().incidentCreated());
        verify(supportIncidentRepository, never()).save(any());
    }

    @Test
    void reportCustomerNoshow_rejectedAfterExecutionStarted() {
        UUID dealId = UUID.randomUUID();
        UUID executorId = UUID.randomUUID();
        Deal d = Deal.builder()
                .id(dealId)
                .dealType("task")
                .status("active")
                .executorId(executorId)
                .customerId(UUID.randomUUID())
                .taskExecutorReportedArrivalAt(Instant.now())
                .taskExecutionStartedAt(Instant.now())
                .build();
        var dealRepo = (com.solvehelp.platform.repository.DealRepository)
                ReflectionTestUtils.getField(dealsService, "dealRepository");
        when(dealRepo.findById(dealId)).thenReturn(Optional.of(d));

        assertTrue(dealsService.reportTaskCustomerNoShow(dealId, executorId, "поздно").isEmpty());
        verify(supportIncidentRepository, never()).save(any());
    }
}
