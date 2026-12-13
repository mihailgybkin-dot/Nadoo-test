package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.DepositPenaltyClaimRepository;
import com.solvehelp.platform.repository.VerificationDocumentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Локальный превью нового шаблона акта.
 * Запуск: mvn -Dtest=HandoverActPdfPreviewTest -Dhandover.act.preview=true test
 * PDF: target/handover-act-preview.pdf и target/handover-return-act-preview.pdf
 */
class HandoverActPdfPreviewTest {

    @Test
    @EnabledIfSystemProperty(named = "handover.act.preview", matches = "true")
    void writePreviewPdfs() throws Exception {
        UploadService uploads = mock(UploadService.class);
        DepositPenaltyClaimRepository claims = mock(DepositPenaltyClaimRepository.class);
        VerificationDocumentRepository docs = mock(VerificationDocumentRepository.class);
        when(docs.findByUserIdOrderByCreatedAtDesc(any())).thenReturn(List.of());
        HandoverActPdfService svc = new HandoverActPdfService(uploads, claims, docs);

        Instant now = Instant.parse("2026-12-02T07:58:00Z");
        Deal deal = Deal.builder()
                .id(UUID.fromString("96e4a1e3-ed01-4b23-87c7-4344a1a048cf"))
                .dealType("rental")
                .status("active")
                .escrowFirstPeriodRub(new BigDecimal("800.00"))
                .escrowDepositRub(new BigDecimal("5000.00"))
                .deliveryFeeRub(BigDecimal.ZERO)
                .landlordHandoverConfirmedAt(now)
                .tenantReceiptConfirmedAt(now.plusSeconds(120))
                .returnRequestedAt(now.plusSeconds(3600))
                .completedAt(now.plusSeconds(4000))
                .depositMethod("platform")
                .build();

        User landlord = User.builder()
                .id(UUID.randomUUID())
                .lastName("Иванов")
                .firstName("Пётр")
                .middleName("Сергеевич")
                .build();
        User tenant = User.builder()
                .id(UUID.randomUUID())
                .lastName("Сидорова")
                .firstName("Анна")
                .middleName("Игоревна")
                .build();

        Path outDir = Path.of("target");
        Files.createDirectories(outDir);

        byte[] handover = svc.buildPdf(deal, "Дрель Bosch Professional GSB 13 RE", landlord, tenant, false);
        Path handoverPath = outDir.resolve("handover-act-preview.pdf");
        Files.write(handoverPath, handover);
        assertTrue(handover.length > 500);
        System.out.println("Wrote " + handoverPath.toAbsolutePath());

        byte[] ret = svc.buildPdf(deal, "Дрель Bosch Professional GSB 13 RE", landlord, tenant, true);
        Path returnPath = outDir.resolve("handover-return-act-preview.pdf");
        Files.write(returnPath, ret);
        assertTrue(ret.length > 500);
        System.out.println("Wrote " + returnPath.toAbsolutePath());
    }
}
