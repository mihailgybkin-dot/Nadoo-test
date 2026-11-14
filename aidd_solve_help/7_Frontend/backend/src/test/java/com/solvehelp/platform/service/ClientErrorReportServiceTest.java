package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.ClientErrorReport;
import com.solvehelp.platform.repository.ClientErrorReportRepository;
import com.solvehelp.platform.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClientErrorReportServiceTest {

    @Mock ClientErrorReportRepository reportRepository;
    @Mock UserRepository userRepository;
    @Mock NotificationService notificationService;

    @InjectMocks ClientErrorReportService service;

    @Test
    void resolveManyMarksOpenReportsAndSkipsAlreadyResolved() {
        UUID adminId = UUID.randomUUID();
        UUID openId = UUID.randomUUID();
        UUID doneId = UUID.randomUUID();
        ClientErrorReport open = ClientErrorReport.builder()
                .id(openId)
                .status(ClientErrorReport.STATUS_NEW)
                .source("rental.period")
                .message("err")
                .fingerprint("fp")
                .build();
        ClientErrorReport done = ClientErrorReport.builder()
                .id(doneId)
                .status(ClientErrorReport.STATUS_RESOLVED)
                .source("rental.period")
                .message("old")
                .fingerprint("fp2")
                .build();
        when(reportRepository.findAllById(any())).thenReturn(List.of(open, done));
        when(reportRepository.save(any(ClientErrorReport.class))).thenAnswer(inv -> inv.getArgument(0));

        int n = service.resolveMany(adminId, List.of(openId, doneId), "пачка");

        assertEquals(1, n);
        assertEquals(ClientErrorReport.STATUS_RESOLVED, open.getStatus());
        assertEquals(adminId, open.getResolvedByAdminId());
        assertEquals("пачка", open.getResolutionNote());
        verify(reportRepository, times(1)).save(open);
        verify(reportRepository, never()).save(done);
    }

    @Test
    void resolveManyEmptyListDoesNothing() {
        assertEquals(0, service.resolveMany(UUID.randomUUID(), List.of(), null));
        verify(reportRepository, never()).findAllById(any());
    }
}
