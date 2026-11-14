package com.solvehelp.platform.payment.paygine;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaygineOrderParseTest {

    @Test
    void completedOrderWithPanIsPaidAndLast4Extracted() {
        String xml = """
                <order>
                <id>449420</id>
                <state>COMPLETED</state>
                <operations>
                <operation>
                <id>5020139</id>
                <state>APPROVED</state>
                <pan>220001******0007</pan>
                </operation>
                </operations>
                </order>
                """;
        var doc = PaygineXml.parse(xml).orElseThrow();
        var info = PaygineKubyshkaClient.parseOrder(doc);
        assertTrue(info.paid());
        assertEquals("0007", info.card().last4());
        assertEquals("mir", info.card().brand());
        assertEquals("5020139", info.approvedOperationId());
        assertEquals("", info.reference() == null ? "" : info.reference());
    }

    @Test
    void completedOrderExtractsCardToken() {
        String xml = """
                <order>
                <id>449420</id>
                <state>COMPLETED</state>
                <token>tok_saved_card_01</token>
                <operations>
                <operation>
                <id>5020139</id>
                <state>APPROVED</state>
                <pan>220001******0007</pan>
                </operation>
                </operations>
                </order>
                """;
        var doc = PaygineXml.parse(xml).orElseThrow();
        var info = PaygineKubyshkaClient.parseOrder(doc);
        assertTrue(info.paid());
        assertEquals("tok_saved_card_01", info.token());
    }

    @Test
    void last4FromMaskedPan() {
        assertEquals("0007", PaygineKubyshkaClient.last4FromPan("220001******0007"));
        assertEquals("mir", PaygineKubyshkaClient.brandFromPan("2200019999000007"));
    }

    @Test
    void explicitPayInSuccessDoesNotTreatBlankAsPaid() {
        assertFalse(PaygineKubyshkaClient.isExplicitPayInSuccess(""));
        assertFalse(PaygineKubyshkaClient.isExplicitPayInSuccess(null));
        assertFalse(PaygineKubyshkaClient.isExplicitPayInSuccess("REGISTERED"));
        assertTrue(PaygineKubyshkaClient.isExplicitPayInSuccess("SUCCESS"));
    }

    @Test
    void sdOperationEmptyOrRegisteredStateIsSuccess() {
        assertTrue(PaygineKubyshkaClient.isSuccessfulSdState(""));
        assertTrue(PaygineKubyshkaClient.isSuccessfulSdState("APPROVED"));
        assertTrue(PaygineKubyshkaClient.isSuccessfulSdState(null));
        assertFalse(PaygineKubyshkaClient.isSuccessfulSdState("REGISTERED"));
        assertFalse(PaygineKubyshkaClient.isSuccessfulSdState("PENDING"));
    }
}
