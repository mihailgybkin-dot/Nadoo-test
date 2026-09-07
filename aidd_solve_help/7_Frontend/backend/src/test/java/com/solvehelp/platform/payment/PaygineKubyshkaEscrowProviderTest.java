package com.solvehelp.platform.payment;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.payment.paygine.PaygineKubyshkaClient;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.UserBeneficiaryRepository;
import com.solvehelp.platform.service.CardPaymentsService;
import com.solvehelp.platform.service.InstantPayoutService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaygineKubyshkaEscrowProviderTest {

    @Mock EscrowPaymentProperties properties;
    @Mock PlatformFinanceProperties financeProperties;
    @Mock PaygineKubyshkaClient client;
    @Mock DealEscrowRepository dealEscrowRepository;
    @Mock DealRepository dealRepository;
    @Mock InstantPayoutService instantPayoutService;
    @Mock UserBeneficiaryRepository userBeneficiaryRepository;
    @Mock CardPaymentsService cardPaymentsService;

    PaygineKubyshkaEscrowProvider provider;

    @BeforeEach
    void setUp() throws Exception {
        provider = new PaygineKubyshkaEscrowProvider(
                properties,
                financeProperties,
                client,
                dealEscrowRepository,
                dealRepository,
                instantPayoutService,
                userBeneficiaryRepository,
                cardPaymentsService);
        var field = PaygineKubyshkaEscrowProvider.class.getDeclaredField("frontendUrl");
        field.setAccessible(true);
        field.set(provider, "https://app.nadoo.ru");
        lenient().when(properties.paygineSbpBankId()).thenReturn("");
        lenient().when(properties.paygineTestApi()).thenReturn(true);
        lenient().when(userBeneficiaryRepository.findById(any())).thenReturn(Optional.empty());
        lenient().when(instantPayoutService.resolveSbpDestination(any())).thenReturn(Optional.empty());
    }

    @Test
    void payoutToUserUsesBoundLandlordCardNotDumpPan() {
        UUID landlordId = UUID.randomUUID();
        when(properties.enabled()).thenReturn(true);
        when(properties.paygineConfigured()).thenReturn(true);
        when(cardPaymentsService.resolvePayginePayoutDest(landlordId))
                .thenReturn(Optional.of(new CardPaymentsService.PayginePayoutDest(
                        "0080", "2200019999000080", "tok_0080")));
        when(client.payOutToCard(eq(landlordId.toString()), any(), eq("2200019999000080"), eq("tok_0080"), any()))
                .thenReturn(Optional.of("op-out"));

        assertTrue(provider.payoutToUser(landlordId, new BigDecimal("360.00"), "card", null, "rent").isPresent());
        verify(client).payOutToCard(eq(landlordId.toString()), any(), eq("2200019999000080"), eq("tok_0080"), any());
        verify(client, never()).payOutCard(any(), any(), eq("2200019999000105"), any(), any());
    }

    @Test
    void refundGoesToPayerLast4NotDumpPan() {
        UUID dealId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        DealEscrow escrow = DealEscrow.builder()
                .dealId(dealId)
                .payerUserId(tenantId)
                .amountRub(new BigDecimal("1360.00"))
                .status("held")
                .externalPaymentId("14120001")
                .externalDealId(dealId.toString())
                .build();
        when(properties.enabled()).thenReturn(true);
        when(properties.paygineConfigured()).thenReturn(true);
        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));
        when(client.getBalanceKopecks(dealId.toString())).thenReturn(Optional.of(35000L));
        when(client.reverse(eq("14120001"), eq(dealId.toString()), any(), any())).thenReturn(Optional.empty());
        when(client.fetchOrder("14120001")).thenReturn(Optional.of(
                new PaygineKubyshkaClient.OrderInfo(
                        true,
                        new PaygineKubyshkaClient.OrderCard("0007", "mir", "220001******0007"),
                        "op1",
                        dealId.toString(),
                        dealId.toString(),
                        null)));
        when(cardPaymentsService.resolveTestPanForLast4("0007"))
                .thenReturn(Optional.of(CardPaymentsService.PAYGINE_TEST_PAN));
        when(client.payOutToCard(eq(dealId.toString()), any(), eq(CardPaymentsService.PAYGINE_TEST_PAN), isNull(), any()))
                .thenReturn(Optional.of("op-rfc"));

        assertTrue(provider.refund(dealId, new BigDecimal("350.00"), "deposit").isPresent());
        verify(client).payOutToCard(eq(dealId.toString()), any(), eq(CardPaymentsService.PAYGINE_TEST_PAN), isNull(), any());
        verify(client, never()).payOutCard(any(), any(), eq("2200019999000105"), any(), any());
    }

    @Test
    void refundSkipsJunk0105AndUsesTenantOfficialCard() {
        UUID dealId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        DealEscrow escrow = DealEscrow.builder()
                .dealId(dealId)
                .payerUserId(tenantId)
                .amountRub(new BigDecimal("2000.00"))
                .status("held")
                .externalPaymentId("14120002")
                .externalDealId(dealId.toString())
                .build();
        when(properties.enabled()).thenReturn(true);
        when(properties.paygineConfigured()).thenReturn(true);
        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(
                com.solvehelp.platform.domain.Deal.builder().id(dealId).tenantId(tenantId).build()));
        when(client.getBalanceKopecks(dealId.toString())).thenReturn(Optional.of(200000L));
        when(client.reverse(eq("14120002"), eq(dealId.toString()), any(), any())).thenReturn(Optional.empty());
        when(client.fetchOrder("14120002")).thenReturn(Optional.of(
                new PaygineKubyshkaClient.OrderInfo(
                        true,
                        new PaygineKubyshkaClient.OrderCard("0105", "mir", "220001******0105"),
                        "op1",
                        dealId.toString(),
                        dealId.toString(),
                        "tok_0105")));
        when(cardPaymentsService.resolvePaygineChargeCard(tenantId)).thenReturn(Optional.of(
                new CardPaymentsService.SavedPaygineCharge(
                        "0007", null, null, CardPaymentsService.PAYGINE_TEST_PAN)));
        when(client.payOutToCard(eq(dealId.toString()), any(), eq(CardPaymentsService.PAYGINE_TEST_PAN), isNull(), any()))
                .thenReturn(Optional.of("op-rfc"));

        assertTrue(provider.refund(dealId, new BigDecimal("2000.00"), "partial").isPresent());
        verify(client).payOutToCard(eq(dealId.toString()), any(), eq(CardPaymentsService.PAYGINE_TEST_PAN), isNull(), any());
        verify(client, never()).payOutToCard(any(), any(), any(), eq("tok_0105"), any());
    }

    @Test
    void refundFallsBackToTestPanWhenSbpOrderHasNoCard() {
        UUID dealId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        DealEscrow escrow = DealEscrow.builder()
                .dealId(dealId)
                .payerUserId(tenantId)
                .amountRub(new BigDecimal("1000.00"))
                .status("held")
                .externalPaymentId("14120003")
                .externalDealId(dealId.toString())
                .build();
        when(properties.enabled()).thenReturn(true);
        when(properties.paygineConfigured()).thenReturn(true);
        when(properties.paygineTestApi()).thenReturn(true);
        when(properties.paygineTestPayoutPan()).thenReturn(CardPaymentsService.PAYGINE_TEST_PAN);
        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(
                com.solvehelp.platform.domain.Deal.builder().id(dealId).tenantId(tenantId).build()));
        when(client.getBalanceKopecks(dealId.toString())).thenReturn(Optional.of(100000L));
        when(client.reverse(eq("14120003"), eq(dealId.toString()), any(), any())).thenReturn(Optional.empty());
        when(client.fetchOrder("14120003")).thenReturn(Optional.of(
                new PaygineKubyshkaClient.OrderInfo(true, null, "op1", dealId.toString(), dealId.toString(), null)));
        when(cardPaymentsService.resolvePaygineChargeCard(tenantId)).thenReturn(Optional.empty());
        when(client.payOutToCard(eq(dealId.toString()), any(), eq(CardPaymentsService.PAYGINE_TEST_PAN), isNull(), any()))
                .thenReturn(Optional.of("op-rfc"));

        assertTrue(provider.refund(dealId, new BigDecimal("1000.00"), "deposit").isPresent());
        verify(client).payOutToCard(eq(dealId.toString()), any(), eq(CardPaymentsService.PAYGINE_TEST_PAN), isNull(), any());
    }

    @Test
    void refundDoesNotRegisterPayoutWhenPiggyMissing() {
        UUID dealId = UUID.randomUUID();
        DealEscrow escrow = DealEscrow.builder()
                .dealId(dealId)
                .payerUserId(UUID.randomUUID())
                .amountRub(new BigDecimal("1469.00"))
                .status("held")
                .externalPaymentId("14118951")
                .externalDealId(dealId.toString())
                .build();
        when(properties.enabled()).thenReturn(true);
        when(properties.paygineConfigured()).thenReturn(true);
        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));
        when(client.getBalanceKopecks(dealId.toString())).thenReturn(Optional.empty());
        when(client.lastErrorCode()).thenReturn("261");
        when(client.reverse(any(), any(), any(), any())).thenReturn(Optional.empty());

        assertTrue(provider.refund(dealId, new BigDecimal("1469.00"), "cancel").isEmpty());
        verify(client, never()).payOutToCard(any(), any(), any(), any(), any());
    }

    @Test
    void createHoldOpensCardFormInOneRegister() {
        UUID dealId = UUID.randomUUID();
        UUID payerId = UUID.randomUUID();
        String sdRef = dealId.toString();
        when(properties.enabled()).thenReturn(true);
        when(properties.paygineConfigured()).thenReturn(true);
        when(client.register(any(), any(), eq(dealId.toString()), any(), any(), eq(sdRef), eq(true), eq(false)))
                .thenReturn(Optional.of(new PaygineKubyshkaClient.RegisteredOrder(
                        "99002", "REGISTERED", sdRef, "https://test.best2pay.net", "sha256")));
        when(client.payInRedirectUrl(eq("99002"), eq(sdRef), any(), any(), any(), any(), any()))
                .thenReturn("https://test.best2pay.net/webapi/b2puser/sd-services/SDPayIn?id=99002");

        EscrowPaymentProvider.HoldResult hold = provider.createHold(
                dealId, payerId, new BigDecimal("1360.00"),
                "https://app.nadoo.ru/app/deals/" + dealId, "Аренда", null).orElseThrow();

        assertEquals("pending", hold.status());
        assertEquals("99002", hold.externalPaymentId());
        assertTrue(hold.confirmationUrl().contains("SDPayIn"));
        verify(client, never()).payInWithSavedCard(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(client, org.mockito.Mockito.times(1)).register(
                any(), any(), any(), any(), any(), eq(sdRef), eq(true), any(Boolean.class));
    }

    @Test
    void createHoldOpensSbpForm() {
        UUID dealId = UUID.randomUUID();
        UUID payerId = UUID.randomUUID();
        String sdRef = dealId.toString();
        when(properties.enabled()).thenReturn(true);
        when(properties.paygineConfigured()).thenReturn(true);
        when(client.register(any(), any(), eq(dealId.toString()), isNull(), isNull(), eq(sdRef), eq(true), eq(false)))
                .thenReturn(Optional.of(new PaygineKubyshkaClient.RegisteredOrder(
                        "99003", "REGISTERED", sdRef, "https://test.best2pay.net", "sha256")));
        when(client.payInSbpRedirectUrl(eq("99003"), eq(sdRef), isNull(), isNull(), isNull(), any(), any()))
                .thenReturn("https://test.best2pay.net/webapi/b2puser/sd-services/SDPayInSBP?id=99003");

        EscrowPaymentProvider.HoldResult hold = provider.createHold(
                dealId, payerId, new BigDecimal("1360.00"),
                "https://app.nadoo.ru/app/deals/" + dealId, "Аренда",
                java.util.Map.of("pay_method", "sbp")).orElseThrow();

        assertEquals("pending", hold.status());
        assertTrue(hold.confirmationUrl().contains("SDPayInSBP"));
        verify(client).register(any(), any(), eq(dealId.toString()), isNull(), isNull(), eq(sdRef), eq(true), eq(false));
        verify(client).payInSbpRedirectUrl(eq("99003"), eq(sdRef), isNull(), isNull(), isNull(), any(), any());
        verify(client, never()).payInRedirectUrl(any(), any(), any(), any(), any(), any(), any());
    }
}
