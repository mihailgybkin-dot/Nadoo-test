package com.solvehelp.platform.service;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserPaymentMethod;
import com.solvehelp.platform.payment.PaymentProvider;
import com.solvehelp.platform.payment.paygine.PaygineKubyshkaClient;
import com.solvehelp.platform.repository.UserPaymentMethodRepository;
import com.solvehelp.platform.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CardPaymentsServicePaygineBindTest {

    @Mock UserPaymentMethodRepository paymentMethodRepository;
    @Mock UserRepository userRepository;
    @Mock PaymentProvider paymentProvider;
    @Mock EscrowPaymentProperties escrowPaymentProperties;
    @Mock PaygineKubyshkaClient paygineKubyshkaClient;

    CardPaymentsService service;

    @BeforeEach
    void setUp() throws Exception {
        service = new CardPaymentsService(
                paymentMethodRepository,
                userRepository,
                paymentProvider,
                escrowPaymentProperties,
                paygineKubyshkaClient);
        var field = CardPaymentsService.class.getDeclaredField("frontendUrl");
        field.setAccessible(true);
        field.set(service, "https://app.nadoo.ru");
    }

    @Test
    void parseCardBindUserIdReadsUuidAfterPrefix() {
        UUID userId = UUID.fromString("fd9910c2-d105-48fc-9443-9214ddd73946");
        assertEquals(userId, CardPaymentsService.parseCardBindUserId("cbind-" + userId).orElseThrow());
        assertTrue(CardPaymentsService.parseCardBindUserId(userId.toString()).isEmpty());
        assertTrue(CardPaymentsService.parseCardBindUserId("cbind-not-a-uuid").isEmpty());
    }

    @Test
    void paygineParentOrderIdReadsNumericBindOrder() {
        assertEquals("555001", CardPaymentsService.paygineParentOrderId("paygine-555001").orElseThrow());
        assertTrue(CardPaymentsService.paygineParentOrderId(CardPaymentsService.PAYGINE_TEST_METHOD_ID).isEmpty());
        assertTrue(CardPaymentsService.paygineParentOrderId("paygine-0007").isEmpty());
        assertTrue(CardPaymentsService.paygineParentOrderId("yookassa-abc").isEmpty());
    }

    @Test
    void payoutDestUsesBoundCabinetCardTokenFromOperation() {
        UUID landlordId = UUID.randomUUID();
        UserPaymentMethod bound0080 = UserPaymentMethod.builder()
                .userId(landlordId).provider("paygine").paymentMethodId("paygine-14118931")
                .cardLast4("0080").primary(true).createdAt(Instant.now()).build();
        UserPaymentMethod autoTest0007 = UserPaymentMethod.builder()
                .userId(landlordId).provider("paygine")
                .paymentMethodId(CardPaymentsService.PAYGINE_TEST_METHOD_ID)
                .cardLast4("0007").primary(false).createdAt(Instant.now().minusSeconds(600)).build();
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(landlordId))
                .thenReturn(List.of(bound0080, autoTest0007));
        when(paygineKubyshkaClient.fetchCardTokenByOrder("14118931")).thenReturn(Optional.of("tok_0080"));

        CardPaymentsService.PayginePayoutDest dest = service.resolvePayginePayoutDest(landlordId).orElseThrow();

        assertEquals("0080", dest.last4());
        assertEquals("tok_0080", dest.token());
        // Токен сохраняется в способе оплаты — дальше без походов в Б2П.
        assertEquals("tok_0080", bound0080.getCardToken());
    }

    @Test
    void payoutDestNeverFallsBackToAutoTestCardWhenRealBindExists() {
        UUID landlordId = UUID.randomUUID();
        UserPaymentMethod bound0041 = UserPaymentMethod.builder()
                .userId(landlordId).provider("paygine").paymentMethodId("paygine-14118000")
                .cardLast4("0041").primary(true).createdAt(Instant.now()).build();
        UserPaymentMethod autoTest0007 = UserPaymentMethod.builder()
                .userId(landlordId).provider("paygine")
                .paymentMethodId(CardPaymentsService.PAYGINE_TEST_METHOD_ID)
                .cardLast4("0007").primary(false).createdAt(Instant.now().minusSeconds(600)).build();
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(landlordId))
                .thenReturn(List.of(bound0041, autoTest0007));
        when(paygineKubyshkaClient.fetchCardTokenByOrder("14118000")).thenReturn(Optional.empty());

        // Токен не получен — выплата не идёт, но и на автодобавленную 0007 не сваливаемся.
        assertTrue(service.resolvePayginePayoutDest(landlordId).isEmpty());
    }

    @Test
    void testPanNeverDerivedForNonOfficialCards() {
        // Выдуманные 220001999900XX стенд Б2П отклоняет (REJECTED) — PAN только у официальной 0007.
        assertEquals(CardPaymentsService.PAYGINE_TEST_PAN, service.resolveTestPanForLast4("0007").orElseThrow());
        assertTrue(service.resolveTestPanForLast4("0080").isEmpty());
        assertTrue(service.resolveTestPanForLast4("0105").isEmpty());
        assertTrue(service.resolveTestPanForLast4("0041").isEmpty());
    }

    @Test
    void startBindOpensPaygineFormInsteadOfReattachingTestCard() {
        UUID userId = UUID.randomUUID();
        when(escrowPaymentProperties.isPaygineProvider()).thenReturn(true);
        when(paygineKubyshkaClient.isConfigured()).thenReturn(true);
        when(paygineKubyshkaClient.register(any(), anyString(), anyString(), anyString(), anyString(), anyString(), eq(true)))
                .thenReturn(Optional.of(new PaygineKubyshkaClient.RegisteredOrder(
                        "555001", "REGISTERED", CardPaymentsService.paygineBindSdRef(userId),
                        "https://test.best2pay.net", "sha256")));
        when(paygineKubyshkaClient.payInRedirectUrl(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn("https://test.best2pay.net/webapi/b2puser/sd-services/SDPayIn?id=555001");

        Map<String, Object> started = service.startBindCard(userId).orElseThrow();

        assertTrue(String.valueOf(started.get("confirmation_url")).contains("SDPayIn"));
        assertEquals("555001", started.get("payment_id"));
        assertFalse(Boolean.TRUE.equals(started.get("attached")));
    }

    @Test
    void completeBindMakesNewCardPrimary() {
        UUID userId = UUID.randomUUID();
        String sdRef = CardPaymentsService.paygineBindSdRef(userId);
        UserPaymentMethod primary = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId(CardPaymentsService.PAYGINE_TEST_METHOD_ID)
                .cardLast4(CardPaymentsService.PAYGINE_TEST_LAST4)
                .cardType("mir")
                .title("Карта ···· 0007")
                .primary(true)
                .createdAt(Instant.now())
                .build();
        when(paygineKubyshkaClient.fetchOrder("555001")).thenReturn(Optional.of(
                new PaygineKubyshkaClient.OrderInfo(
                        true,
                        new PaygineKubyshkaClient.OrderCard("1111", "visa", "411111******1111"),
                        "9",
                        sdRef,
                        sdRef,
                        "tok_visa_1111")));
        when(paymentMethodRepository.findByUserIdAndPaymentMethodId(eq(userId), anyString()))
                .thenReturn(Optional.empty());
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId))
                .thenReturn(List.of(primary));
        when(paymentMethodRepository.findFirstByUserIdAndPrimaryTrue(userId))
                .thenReturn(Optional.of(primary));
        when(paymentMethodRepository.save(any())).thenAnswer(inv -> {
            UserPaymentMethod pm = inv.getArgument(0);
            if (pm.getId() == null) {
                pm.setId(UUID.randomUUID());
            }
            return pm;
        });
        when(userRepository.findById(userId)).thenReturn(Optional.of(User.builder().id(userId).build()));

        Map<String, Object> saved = service.completePaygineBind(userId, "555001");

        assertTrue(Boolean.TRUE.equals(saved.get("attached")));
        ArgumentCaptor<UserPaymentMethod> cap = ArgumentCaptor.forClass(UserPaymentMethod.class);
        verify(paymentMethodRepository, org.mockito.Mockito.atLeastOnce()).save(cap.capture());
        UserPaymentMethod extra = cap.getAllValues().stream()
                .filter(pm -> "1111".equals(pm.getCardLast4()))
                .findFirst()
                .orElseThrow();
        assertEquals("paygine-555001", extra.getPaymentMethodId());
        assertEquals("tok_visa_1111", extra.getCardToken());
        assertTrue(extra.isPrimary());
        assertFalse(primary.isPrimary());
    }

    @Test
    void resolvePaygineChargeCardUsesTestPanOnTestApi() {
        UUID userId = UUID.randomUUID();
        UserPaymentMethod primary = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId(CardPaymentsService.PAYGINE_TEST_METHOD_ID)
                .cardLast4(CardPaymentsService.PAYGINE_TEST_LAST4)
                .cardType("mir")
                .primary(true)
                .createdAt(Instant.now())
                .build();
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId))
                .thenReturn(List.of(primary));
        when(escrowPaymentProperties.paygineTestApi()).thenReturn(true);

        CardPaymentsService.SavedPaygineCharge charge = service.resolvePaygineChargeCard(userId).orElseThrow();

        assertEquals(CardPaymentsService.PAYGINE_TEST_LAST4, charge.last4());
        assertEquals(CardPaymentsService.PAYGINE_TEST_PAN, charge.testPan());
        assertTrue(charge.canCharge());
    }

    @Test
    void resolvePaygineChargeCardUsesStoredToken() {
        UUID userId = UUID.randomUUID();
        UserPaymentMethod primary = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId("paygine-555001")
                .cardLast4("1111")
                .cardToken("tok_saved")
                .cardType("visa")
                .primary(true)
                .createdAt(Instant.now())
                .build();
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId))
                .thenReturn(List.of(primary));

        CardPaymentsService.SavedPaygineCharge charge = service.resolvePaygineChargeCard(userId).orElseThrow();

        assertEquals("tok_saved", charge.token());
        assertEquals("555001", charge.parentOrderId());
        assertTrue(charge.canCharge());
    }

    @Test
    void resolvePaygineChargeCardUsesParentOrderWithoutToken() {
        UUID userId = UUID.randomUUID();
        UserPaymentMethod primary = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId("paygine-14118931")
                .cardLast4("0080")
                .primary(true)
                .createdAt(Instant.now())
                .build();
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId))
                .thenReturn(List.of(primary));
        when(paygineKubyshkaClient.fetchCardTokenByOrder("14118931")).thenReturn(Optional.empty());

        CardPaymentsService.SavedPaygineCharge charge = service.resolvePaygineChargeCard(userId).orElseThrow();

        assertEquals("14118931", charge.parentOrderId());
        assertTrue(charge.canCharge());
    }

    @Test
    void testPanForLast4OnlyOfficialMir0007() {
        assertEquals(CardPaymentsService.PAYGINE_TEST_PAN, CardPaymentsService.testPanForLast4("0007"));
        assertTrue(service.resolveTestPanForLast4("0007").isPresent());
        assertTrue(service.resolveTestPanForLast4("0080").isEmpty());
        assertTrue(service.resolveTestPanForLast4("0105").isEmpty());
    }

    @Test
    void resolvePayginePayoutDestUsesCurrentPrimaryBoundCard() {
        UUID userId = UUID.randomUUID();
        UserPaymentMethod older = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId("paygine-14118931")
                .cardLast4("0080")
                .cardToken("tok_0080")
                .primary(false)
                .createdAt(Instant.now().minusSeconds(3600))
                .build();
        UserPaymentMethod current = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId("paygine-15100001")
                .cardLast4("1234")
                .cardToken("tok_1234")
                .primary(true)
                .createdAt(Instant.now())
                .build();
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId))
                .thenReturn(List.of(current, older));

        CardPaymentsService.PayginePayoutDest dest = service.resolvePayginePayoutDest(userId).orElseThrow();
        assertEquals("1234", dest.last4());
        assertEquals("tok_1234", dest.token());
        assertTrue(service.resolvePayginePayoutPan(userId).isEmpty());
    }

    @Test
    void resolvePayginePayoutDestSkipsSyntheticPrimaryIfUserBoundACard() {
        UUID userId = UUID.randomUUID();
        UserPaymentMethod synthetic = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId(CardPaymentsService.PAYGINE_TEST_METHOD_ID)
                .cardLast4(CardPaymentsService.PAYGINE_TEST_LAST4)
                .primary(true)
                .createdAt(Instant.now())
                .build();
        UserPaymentMethod bound = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId("paygine-14118931")
                .cardLast4("0080")
                .cardToken("tok_0080")
                .primary(false)
                .createdAt(Instant.now())
                .build();
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId))
                .thenReturn(List.of(synthetic, bound));

        CardPaymentsService.PayginePayoutDest dest = service.resolvePayginePayoutDest(userId).orElseThrow();
        assertEquals("0080", dest.last4());
        assertEquals("tok_0080", dest.token());
    }

    @Test
    void resolvePayginePayoutDestUsesBoundCardNotAutoTestWhenNoToken() {
        UUID userId = UUID.randomUUID();
        UserPaymentMethod synthetic = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId(CardPaymentsService.PAYGINE_TEST_METHOD_ID)
                .cardLast4(CardPaymentsService.PAYGINE_TEST_LAST4)
                .primary(true)
                .createdAt(Instant.now())
                .build();
        UserPaymentMethod boundNoToken = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId("paygine-14118931")
                .cardLast4("0080")
                .primary(false)
                .createdAt(Instant.now())
                .build();
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId))
                .thenReturn(List.of(synthetic, boundNoToken));
        when(paygineKubyshkaClient.fetchCardTokenByOrder("14118931")).thenReturn(Optional.of("tok_0080"));

        // Привязанная в ЛК карта важнее автодобавленной тестовой 0007; токен берём у webapi/Operation.
        CardPaymentsService.PayginePayoutDest dest = service.resolvePayginePayoutDest(userId).orElseThrow();
        assertEquals("0080", dest.last4());
        assertEquals("tok_0080", dest.token());
    }

    @Test
    void resolvePayginePayoutDestNeverUsesJunk0105() {
        UUID userId = UUID.randomUUID();
        UserPaymentMethod junk = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId("paygine-15109999")
                .cardLast4("0105")
                .cardToken("tok_0105")
                .primary(true)
                .createdAt(Instant.now())
                .build();
        UserPaymentMethod bound = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId("paygine-14118931")
                .cardLast4("0080")
                .cardToken("tok_0080")
                .primary(false)
                .createdAt(Instant.now().minusSeconds(60))
                .build();
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId))
                .thenReturn(List.of(junk, bound));

        CardPaymentsService.PayginePayoutDest dest = service.resolvePayginePayoutDest(userId).orElseThrow();
        assertEquals("0080", dest.last4());
        assertEquals("tok_0080", dest.token());
    }

    @Test
    void resolvePaygineChargeCardSkipsJunk0105AndUsesOfficialTest() {
        UUID userId = UUID.randomUUID();
        UserPaymentMethod junk = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId("paygine-15109999")
                .cardLast4("0105")
                .cardToken("tok_0105")
                .primary(true)
                .createdAt(Instant.now())
                .build();
        UserPaymentMethod official = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId(CardPaymentsService.PAYGINE_TEST_METHOD_ID)
                .cardLast4(CardPaymentsService.PAYGINE_TEST_LAST4)
                .primary(false)
                .createdAt(Instant.now())
                .build();
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId))
                .thenReturn(List.of(junk, official));
        when(escrowPaymentProperties.paygineTestApi()).thenReturn(true);

        CardPaymentsService.SavedPaygineCharge charge = service.resolvePaygineChargeCard(userId).orElseThrow();
        assertEquals(CardPaymentsService.PAYGINE_TEST_LAST4, charge.last4());
        assertEquals(CardPaymentsService.PAYGINE_TEST_PAN, charge.testPan());
    }

    @Test
    void officialTestCardKeepsPanFallbackEvenWhenTokenPresent() {
        UUID userId = UUID.randomUUID();
        UserPaymentMethod official = UserPaymentMethod.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .provider("paygine")
                .paymentMethodId(CardPaymentsService.PAYGINE_TEST_METHOD_ID)
                .cardLast4(CardPaymentsService.PAYGINE_TEST_LAST4)
                .cardToken("tok_0007")
                .primary(true)
                .createdAt(Instant.now())
                .build();
        when(paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId))
                .thenReturn(List.of(official));
        when(escrowPaymentProperties.paygineTestApi()).thenReturn(true);

        CardPaymentsService.SavedPaygineCharge charge = service.resolvePaygineChargeCard(userId).orElseThrow();
        assertEquals("tok_0007", charge.token());
        assertEquals(CardPaymentsService.PAYGINE_TEST_PAN, charge.testPan());
    }
}
