package com.solvehelp.platform.payment.paygine;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.service.CardPaymentsService;
import com.solvehelp.platform.service.EscrowPaymentService;
import com.solvehelp.platform.service.SubscriptionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaygineEscrowWebhookServiceTest {

    @Mock EscrowPaymentProperties properties;
    @Mock EscrowPaymentService escrowPaymentService;
    @Mock DealEscrowRepository dealEscrowRepository;
    @Mock CardPaymentsService cardPaymentsService;
    @Mock SubscriptionService subscriptionService;

    PaygineEscrowWebhookService service;

    @BeforeEach
    void setUp() {
        service = new PaygineEscrowWebhookService(
                properties, escrowPaymentService, dealEscrowRepository, cardPaymentsService, subscriptionService);
        when(properties.paygineConfigured()).thenReturn(true);
        when(properties.payginePassword()).thenReturn("test");
    }

    @Test
    void approvedOperationMarksHold() {
        UUID dealId = UUID.fromString("fd9910c2-d105-48fc-9443-9214ddd73946");
        String xml = """
                <operation>
                <order_id>449420</order_id>
                <order_state>COMPLETED</order_state>
                <reference>fd9910c2-d105-48fc-9443-9214ddd73946</reference>
                <id>413017</id>
                <date>2021.09.22 16:19:16</date>
                <type>PURCHASE</type>
                <state>APPROVED</state>
                <reason_code>1</reason_code>
                <message>ok</message>
                <amount>10000</amount>
                <currency>643</currency>
                <signature>PLACEHOLDER</signature>
                </operation>
                """;
        xml = withValidSignature(xml, "test");
        DealEscrow escrow = new DealEscrow();
        escrow.setDealId(dealId);
        escrow.setProviderId("paygine");
        escrow.setExternalPaymentId("449420");
        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));

        assertEquals(PaygineEscrowWebhookService.Result.OK, service.handleRaw(xml));
        verify(escrowPaymentService).onHoldSucceeded(eq(dealId), eq("449420"), eq("held"));
    }

    @Test
    void authorizeOperationMarksAuthorizedNotHeld() {
        UUID dealId = UUID.fromString("fd9910c2-d105-48fc-9443-9214ddd73946");
        String xml = """
                <operation>
                <order_id>4499741626</order_id>
                <order_state>AUTHORIZED</order_state>
                <reference>fd9910c2-d105-48fc-9443-9214ddd73946</reference>
                <id>5243675794</id>
                <type>AUTHORIZE</type>
                <state>APPROVED</state>
                <reason_code>1</reason_code>
                <signature>PLACEHOLDER</signature>
                </operation>
                """;
        xml = withValidSignature(xml, "test");
        DealEscrow escrow = new DealEscrow();
        escrow.setDealId(dealId);
        escrow.setProviderId("paygine");
        escrow.setExternalPaymentId("4499741626");
        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));

        assertEquals(PaygineEscrowWebhookService.Result.OK, service.handleRaw(xml));
        verify(escrowPaymentService).onHoldSucceeded(eq(dealId), eq("4499741626"), eq("authorized"));
    }

    @Test
    void badSignatureRejected() {
        String xml = """
                <operation>
                <order_id>1</order_id>
                <state>APPROVED</state>
                <signature>aaaa</signature>
                </operation>
                """;
        assertEquals(PaygineEscrowWebhookService.Result.BAD_SIGNATURE, service.handleRaw(xml));
    }

    @Test
    void cardBindReferenceSavesWalletCard() {
        UUID userId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        String xml = """
                <operation>
                <order_id>777001</order_id>
                <order_state>COMPLETED</order_state>
                <reference>cbind-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee</reference>
                <sd_ref>cbind-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee</sd_ref>
                <id>413017</id>
                <state>APPROVED</state>
                <reason_code>1</reason_code>
                <signature>PLACEHOLDER</signature>
                </operation>
                """;
        xml = withValidSignature(xml, "test");
        when(cardPaymentsService.completePaygineBind(eq(userId), eq("777001"), any()))
                .thenReturn(Map.of("attached", true));

        assertEquals(PaygineEscrowWebhookService.Result.OK, service.handleRaw(xml));
        verify(cardPaymentsService).completePaygineBind(eq(userId), eq("777001"), any());
        verify(escrowPaymentService, never()).onHoldSucceeded(any(), any());
    }

    private static String withValidSignature(String xml, String password) {
        var doc = PaygineXml.parse(xml).orElseThrow();
        StringBuilder concat = new StringBuilder();
        PaygineXml.childTexts(doc).forEach((k, v) -> {
            if (!"signature".equalsIgnoreCase(k)) {
                concat.append(v == null ? "" : v);
            }
        });
        concat.append(password);
        String sig = PaygineSignature.signConcatenated(concat.toString());
        return xml.replace("PLACEHOLDER", sig);
    }
}
