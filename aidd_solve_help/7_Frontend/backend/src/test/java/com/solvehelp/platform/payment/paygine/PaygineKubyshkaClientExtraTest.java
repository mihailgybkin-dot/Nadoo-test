package com.solvehelp.platform.payment.paygine;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaygineKubyshkaClientExtraTest {

    @Test
    void uniqueKeyIsApiSafe() {
        UUID id = UUID.fromString("14040ed4-92fd-49dd-81de-69ab221b3684");
        String key = PaygineKubyshkaClient.sanitizeUniqueKey("n" + id.toString().replace("-", "").substring(0, 12) + "out");
        assertEquals("n14040ed492fdout", key);
        assertTrue(key.matches("[0-9A-Za-z_-]+"));
    }

    @Test
    void payInChargeResultTwoArgHasNoAutoPost() {
        var r = new PaygineKubyshkaClient.PayInChargeResult(true, null);
        org.junit.jupiter.api.Assertions.assertFalse(r.hasAutoPost());
        org.junit.jupiter.api.Assertions.assertTrue(r.paid());
    }

    @Test
    void officialKubyshkaPathsMatchGubkinSchema() {
        assertEquals("/webapi/Register", PaygineApiPaths.REGISTER);
        assertEquals("/webapi/b2puser/sd-services/SDPayIn", PaygineApiPaths.SD_PAY_IN);
        assertEquals("/webapi/b2puser/sd-services/SDPayOut", PaygineApiPaths.SD_PAY_OUT);
        assertEquals("/webapi/b2puser/sd-services/SDPayOutSBPPrecheck", PaygineApiPaths.SD_PAY_OUT_SBP_PRECHECK);
        assertEquals("/webapi/b2puser/sd-services/SDPayOutSBP", PaygineApiPaths.SD_PAY_OUT_SBP);
        assertEquals("/webapi/b2puser/sd-services/SDPurchase", PaygineApiPaths.SD_PURCHASE);
        assertEquals("/webapi/b2puser/sd-services/SDPayInSBP", PaygineApiPaths.SD_PAY_IN_SBP);
        assertEquals("/webapi/b2puser/sd-services/SDPayInSBPQRLink", PaygineApiPaths.SD_PAY_IN_SBP_QR);
        // Двухстадийный холд (схема Anna / drawio): Debit → Complete
        assertEquals("/webapi/b2puser/sd-services/SDPayInDebit", PaygineApiPaths.SD_PAY_IN_DEBIT);
        assertEquals("/webapi/b2puser/sd-services/SDPayInDebit2", PaygineApiPaths.SD_PAY_IN_DEBIT2);
        assertEquals("/webapi/b2puser/sd-services/SDComplete", PaygineApiPaths.SD_COMPLETE);
        assertEquals("/webapi/sd/SDComplete", PaygineApiPaths.SD_COMPLETE_CLASSIC);
        // Тестовая имитация СБП живёт в корне хоста; /webapi/test/SBPTestCase Apache отдаёт 403 всем
        assertEquals("/test/SBPTestCase", PaygineApiPaths.SBP_TEST_CASE);
        assertEquals("/webapi/Purchase", PaygineApiPaths.PURCHASE);
        assertEquals("/webapi/Recurring", PaygineApiPaths.RECURRING);
    }

    @Test
    void plainRegisterBodyIsOrderId() {
        var doc = PaygineKubyshkaClient.plainOrderDocument("15751519").orElseThrow();
        assertEquals("15751519", PaygineXml.child(doc, "id"));
        assertEquals("REGISTERED", PaygineXml.child(doc, "state"));
        assertTrue(PaygineKubyshkaClient.plainOrderDocument("<html></html>").isEmpty());
    }

    @Test
    void fiscalPositionsMatchesRegisterFormat() {
        assertEquals("1;96900;6;NADOO", PaygineKubyshkaClient.fiscalPositions(96900));
        String fiscal = PaygineKubyshkaClient.platformFeeFiscalData(3208, "payer@example.com");
        assertTrue(fiscal.contains("\"type\":1"));
        assertTrue(fiscal.contains("\"itemId\":1"));
        assertTrue(fiscal.contains("\"paymentMethodType\":1"));
        assertTrue(fiscal.contains("\"paymentSubjectType\":1"));
        assertTrue(fiscal.contains("\"supplierINN\":\"190402023103\""));
        assertTrue(fiscal.contains("\"phones\":[\"+79230158888\"]"));
        assertTrue(fiscal.contains("\"customerContact\":\"payer@example.com\""));
        assertTrue(fiscal.contains("\"text\":\"Сервисный сбор Nadoo\""));
        assertTrue(fiscal.contains("\"name\":\"ИП Губкин Михаил Александрович\""));
        assertTrue(fiscal.contains("\"quantity\":1"));
        assertTrue(fiscal.contains("\"taxationSystem\":0"));
        assertTrue(fiscal.contains("\"payments\":[{\"type\":2,\"amount\":3208}]"));
        String guest = PaygineKubyshkaClient.platformFeeFiscalData(1000, "tenant@example.com",
                PaygineKubyshkaClient.FISCAL_SERVICE_FEE_TEXT);
        assertTrue(guest.contains("\"text\":\"Сервисный сбор Nadoo\""));
        assertTrue(guest.contains("\"customerContact\":\"tenant@example.com\""));
        String host = PaygineKubyshkaClient.platformFeeFiscalData(500, "landlord@example.com",
                PaygineKubyshkaClient.FISCAL_SERVICE_FEE_TEXT);
        assertTrue(host.contains("\"text\":\"Сервисный сбор Nadoo\""));
        assertTrue(host.contains("\"customerContact\":\"landlord@example.com\""));
    }

    @Test
    void sdPurchaseFiscalModesMatchAnnaAndLegacy() {
        Map<String, String> form = new java.util.LinkedHashMap<>();
        PaygineKubyshkaClient.applySdPurchaseFiscal(form, 3500, "nadoohelp@mail.ru", "NADOO", "fiscaldata");
        assertTrue(form.containsKey("fiscaldata"));
        assertFalse(form.containsKey("fiscal_positions"));
        String decoded = new String(java.util.Base64.getDecoder().decode(form.get("fiscaldata")),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(decoded.contains("customerContact"));

        PaygineKubyshkaClient.applySdPurchaseFiscal(form, 3500, "nadoohelp@mail.ru", "NADOO", "both");
        assertTrue(form.containsKey("fiscaldata"));
        assertEquals("1;3500;6;NADOO", form.get("fiscal_positions"));

        PaygineKubyshkaClient.applySdPurchaseFiscal(form, 3500, null, "NADOO", "positions");
        assertFalse(form.containsKey("fiscaldata"));
        assertEquals("1;3500;6;NADOO", form.get("fiscal_positions"));
    }

    @Test
    void duplicateErrorCodeIsRecognized() {
        var doc = PaygineXml.parse("""
                <?xml version="1.0" encoding="UTF-8"?>
                <error>
                    <duplicated_operation>
                        <unique_key>n14040ed492fdout</unique_key>
                        <id>449800</id>
                    </duplicated_operation>
                    <code>299</code>
                    <description>unique_key is not unique</description>
                </error>
                """).orElseThrow();
        assertTrue(PaygineXml.isError(doc));
        assertEquals("299", PaygineXml.child(doc, "code"));
        assertEquals("449800", PaygineXml.descendant(doc, "id"));
    }

    @Test
    void debitParentSignatureOmitsRecurrentIdLikePan() {
        var parent = PaygineKubyshkaClient.debitSignatureVariants("", "", "16136104", "deal-sd");
        assertEquals(2, parent.size());
        assertEquals(java.util.List.of("id"), java.util.Arrays.asList(parent.get(0)));
        assertEquals(java.util.List.of("id", "sd_ref"), java.util.Arrays.asList(parent.get(1)));
        EscrowPaymentProperties props = mock(EscrowPaymentProperties.class);
        when(props.paygineSector()).thenReturn("9778");
        when(props.payginePassword()).thenReturn("test");
        var client = new PaygineKubyshkaClient(props);
        Map<String, String> form = client.buildDebitCardForm(
                "16137829", "deal-sd", "", "", "16136104", "sha256", new String[]{"id"});
        assertEquals("16136104", form.get("recurrent_id"));
        assertEquals(PaygineSignature.signWith("sha256", "test", "9778", "16137829"), form.get("signature"));
        assertNotEquals(
                PaygineSignature.signWith("sha256", "test", "9778", "16137829", "16136104"),
                form.get("signature"));
    }

    @Test
    void silentPayInFormSignsTokenAndOmitsDummyPan() {
        EscrowPaymentProperties props = mock(EscrowPaymentProperties.class);
        when(props.paygineSector()).thenReturn("9778");
        when(props.payginePassword()).thenReturn("test");
        var client = new PaygineKubyshkaClient(props);
        Map<String, String> form = client.buildSilentPayInForm(
                "14129458", "deal-sd", "payer-1", "tok_abc",
                "2200019999000007", "14129386",
                "https://app.nadoo.ru/ok", "https://app.nadoo.ru/fail", "sha256");
        assertEquals("tok_abc", form.get("token"));
        assertFalse(form.containsKey("pan"));
        assertFalse(form.containsKey("cvc"));
        assertFalse(form.containsKey("recurrent_id"));
        assertEquals("1", form.get("mode"));
        Map<String, String> server = PaygineKubyshkaClient.serverSilentPayInForm(form);
        assertEquals("1", server.get("mode"));
        assertEquals("pay", server.get("action"));
        assertFalse(server.containsKey("url"));
        assertFalse(server.containsKey("failurl"));
        assertEquals(form.get("signature"), server.get("signature"));
        assertEquals(
                PaygineKubyshkaClient.signSdPayIn("sha256", "test", "9778", "14129458",
                        "tok_abc", "payer-1", "deal-sd"),
                form.get("signature"));
        assertEquals(
                PaygineSignature.signWith("sha256", "test", "9778", "14129458", "tok_abc", "payer-1", "deal-sd"),
                form.get("signature"));
    }

    @Test
    void registerFormIncludesReturnUrlsWithoutChangingSignatureFields() {
        EscrowPaymentProperties props = mock(EscrowPaymentProperties.class);
        when(props.payginePassword()).thenReturn("test");
        var client = new PaygineKubyshkaClient(props);
        Map<String, String> form = client.buildRegisterForm(
                10000, "NADOO rent", "deal-1",
                "https://app.nadoo.ru/app/rentals/active/x?escrow=done",
                "https://app.nadoo.ru/app/rentals/active/x?escrow=fail",
                "sd-1", true, false, "9778", "643");
        assertEquals("https://app.nadoo.ru/app/rentals/active/x?escrow=done", form.get("url"));
        assertEquals("https://app.nadoo.ru/app/rentals/active/x?escrow=fail", form.get("failurl"));
        assertEquals("1", form.get("recurrent"));
        assertTrue(form.containsKey("signature"));
        assertFalse(form.containsKey("mode"));
        assertEquals("1;10000;6;NADOO", form.get("fiscal_positions"));
        assertFalse(form.containsKey("fiscaldata"));
        assertFalse(form.containsKey("acc_number"));
        assertFalse(form.containsKey("email"));
    }

    @Test
    void feeRegisterFormHasFiscaldataAndAccNumberPerAnna() {
        EscrowPaymentProperties props = mock(EscrowPaymentProperties.class);
        when(props.payginePassword()).thenReturn("test");
        when(props.payginePlatformAccount()).thenReturn("40802810100000000001");
        var client = new PaygineKubyshkaClient(props);
        Map<String, String> form = client.buildRegisterForm(
                3500, "NADOO", "fee-1", null, null, "sd-fee", false, false,
                "9778", "643", true, "tenant@example.com");
        assertEquals("1;3500;6;NADOO", form.get("fiscal_positions"));
        assertTrue(form.containsKey("fiscaldata"));
        assertTrue(form.get("fiscaldata").contains("\"paymentMethodType\":1"));
        assertTrue(form.get("fiscaldata").contains("\"taxationSystem\":0"));
        assertTrue(form.get("fiscaldata").contains("\"supplierINN\":\"190402023103\""));
        assertTrue(form.get("fiscaldata").contains("\"customerContact\":\"tenant@example.com\""));
        assertEquals("40802810100000000001", form.get("acc_number"));
        assertEquals("tenant@example.com", form.get("email"));

        Map<String, String> shortFee = client.buildRegisterForm(
                3500, "NADOO", "fee-2", null, null, "sd-fee", false, false,
                "9778", "643", true, "tenant@example.com", false);
        assertFalse(shortFee.containsKey("fiscaldata"));
        assertEquals("1;3500;6;NADOO", shortFee.get("fiscal_positions"));
        assertEquals("40802810100000000001", shortFee.get("acc_number"));
    }

    @Test
    void payInPageUrlOmitsReturnUrls() {
        EscrowPaymentProperties props = mock(EscrowPaymentProperties.class);
        when(props.paygineSector()).thenReturn("9778");
        when(props.payginePassword()).thenReturn("test");
        var client = new PaygineKubyshkaClient(props);
        String card = client.payInRedirectUrl("141", "sd-1", "https://app.nadoo.ru/ok",
                "https://app.nadoo.ru/fail", "payer-1", "https://test.best2pay.net", "sha256");
        String sbp = client.payInSbpRedirectUrl("141", "sd-1", "https://app.nadoo.ru/ok",
                "https://app.nadoo.ru/fail", "payer-1", "https://test.best2pay.net", "sha256");
        assertTrue(card.contains("/webapi/b2puser/sd-services/SDPayIn?"));
        assertTrue(sbp.contains("/webapi/b2puser/sd-services/SDPayInSBP?"));
        assertFalse(card.contains("url="));
        assertFalse(card.contains("failurl="));
        assertFalse(sbp.contains("url="));
        assertFalse(sbp.contains("failurl="));
        assertFalse(card.contains("payer_id="));
        assertFalse(sbp.contains("payer_id="));
        assertTrue(card.contains("signature="));
        String cardSig = PaygineSignature.signWith("sha256", "test", "9778", "141", "sd-1");
        assertTrue(java.net.URLDecoder.decode(sbp, java.nio.charset.StandardCharsets.UTF_8).contains(cardSig));
        assertTrue(java.net.URLDecoder.decode(card, java.nio.charset.StandardCharsets.UTF_8).contains(cardSig));
        assertTrue(sbp.contains("mode=1"));
        assertFalse(card.contains("mode="));
    }

    @Test
    void htmlSignatureErrorIsRecognized() {
        assertTrue(PaygineKubyshkaClient.isHtmlSignatureError(
                "<html><title>Ошибка</title>Ошибка: неверная цифровая подпись.</html>"));
        assertFalse(PaygineKubyshkaClient.isHtmlSignatureError("<!doctype html><form>card</form>"));
    }

    @Test
    void describeNonXmlExplainsForbiddenTestApi() {
        String msg = PaygineKubyshkaClient.describeNonXml("/webapi/test/SBPTestCase",
                "<!DOCTYPE HTML><html><head><title>403 Forbidden</title></head>"
                        + "<body><h1>Forbidden</h1><p>You don't have permission to access this resource.</p></body></html>");
        assertTrue(msg.contains("403"));
        assertTrue(msg.contains("SBPTestCase"));
        assertFalse(msg.contains("non-xml response"));
        String registerMsg = PaygineKubyshkaClient.describeNonXml("/webapi/Register",
                "<html><head><title>403 Forbidden</title></head><body><h1>Forbidden</h1></body></html>");
        assertTrue(registerMsg.contains("/webapi/Register"));
        assertFalse(registerMsg.contains("SBPTestCase"));
    }

    @Test
    void sbpPayInErrorHtmlIsDetected() {
        assertTrue(PaygineKubyshkaClient.isSbpPayInErrorHtml(
                "<html><title>Ошибка</title><body>Ошибка: внутренняя ошибка.</body></html>"));
        assertFalse(PaygineKubyshkaClient.isSbpPayInErrorHtml(
                "<html><div data-sbp=\"sbp\">nspk QRC</div></html>"));
    }

    @Test
    void sbpPayInWithCaseKeepsPageSignature() {
        var client = new PaygineKubyshkaClient(mock(EscrowPaymentProperties.class));
        Map<String, String> form = client.buildSbpPayInWithCaseForm(
                "14195312", "deal-sd", 150, "9778", "test", "page");
        assertEquals("150", form.get("case_id"));
        assertEquals("deal-sd", form.get("sd_ref"));
        assertEquals(PaygineSignature.sign("test", "9778", "14195312", "deal-sd"), form.get("signature"));
    }

    @Test
    void sbpTestCaseUrlContainsCaseId() {
        EscrowPaymentProperties props = mock(EscrowPaymentProperties.class);
        when(props.paygineSector()).thenReturn("9778");
        when(props.payginePassword()).thenReturn("test");
        when(props.paygineApiUrl()).thenReturn("https://test.best2pay.net");
        var client = new PaygineKubyshkaClient(props);
        String url = client.sbpTestCaseUrl("99099", 150);
        assertTrue(url.startsWith("https://test.best2pay.net/test/SBPTestCase?"));
        assertTrue(url.contains("case_id=150"));
        assertTrue(url.contains("order_id=99099"));
        assertFalse(url.contains("&id="));
        assertTrue(url.contains("mode=1"));
    }

    /** Подобрано на test.best2pay.net 07.09.2026: order_id (не id), подпись sector + case_id + order_id. */
    @Test
    void sbpTestCaseFormUsesOrderIdParamAndCaseIdFirstInSignature() {
        EscrowPaymentProperties props = mock(EscrowPaymentProperties.class);
        when(props.payginePassword()).thenReturn("test");
        var client = new PaygineKubyshkaClient(props);
        Map<String, String> form = client.buildSbpTestCaseForm("99099", 150, "9778", "test");
        assertEquals("9778", form.get("sector"));
        assertEquals("99099", form.get("order_id"));
        assertFalse(form.containsKey("id"));
        assertEquals("150", form.get("case_id"));
        assertEquals("1", form.get("mode"));
        assertEquals(PaygineSignature.sign("test", "9778", "150", "99099"), form.get("signature"));
        assertNotEquals(PaygineSignature.sign("test", "9778", "99099", "150"), form.get("signature"));
    }

    @Test
    void sbpPrecheckWithoutOrderSignsPhoneBankAmountCurrency() {
        EscrowPaymentProperties props = mock(EscrowPaymentProperties.class);
        when(props.paygineSector()).thenReturn("9778");
        when(props.payginePassword()).thenReturn("test");
        var client = new PaygineKubyshkaClient(props);
        Map<String, String> form = client.buildSbpPrecheckForm(
                "sd-1", null, "70115110123", "1crt88888881", "570000", "643");
        assertEquals("570000", form.get("amount"));
        assertFalse(form.containsKey("id"));
        assertEquals(PaygineSignature.sign("test", "9778", "70115110123", "1crt88888881", "570000", "643"),
                form.get("signature"));
    }

    @Test
    void sbpPrecheckWithOrderSignsIdPhoneBankAmount() {
        EscrowPaymentProperties props = mock(EscrowPaymentProperties.class);
        when(props.paygineSector()).thenReturn("9778");
        when(props.payginePassword()).thenReturn("test");
        var client = new PaygineKubyshkaClient(props);
        Map<String, String> form = client.buildSbpPrecheckForm(
                "sd-1", "14261130", "70115110123", "1crt88888881", "570000", "643");
        assertEquals("14261130", form.get("id"));
        assertEquals("570000", form.get("amount"));
        assertEquals(PaygineSignature.sign("test", "9778", "14261130", "70115110123", "1crt88888881", "570000", "643"),
                form.get("signature"));
    }

    @Test
    void sbpPrecheckDoesNotRegisterOn303() {
        assertFalse(PaygineKubyshkaClient.sbpPrecheckNeedsRegisteredOrder("303"));
        assertFalse(PaygineKubyshkaClient.sbpPrecheckNeedsRegisteredOrder("connect"));
        assertTrue(PaygineKubyshkaClient.sbpPrecheckNeedsRegisteredOrder("139"));
        assertTrue(PaygineKubyshkaClient.sbpPrecheckNeedsRegisteredOrder("130"));
    }
}
