package com.solvehelp.platform.payment.paygine;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaygineSignatureTest {

    @Test
    void registerExampleFromAppendix2() {
        // sector=1, amount=100, currency=643, password=test → str=1100643test
        String sig = PaygineSignature.sign("test", "1", "100", "643");
        assertEquals(
                "ZjY2NWJmMjZhM2QyNGUwMGI1NjQ2YzgyOWVhMDdjZWY2N2VkN2EyYWY1ZWIxZmJjMjU4NzIwYzY1MTEzNmZlZQ==",
                sig);
        assertTrue(PaygineSignature.matches(sig,
                "ZjY2NWJmMjZhM2QyNGUwMGI1NjQ2YzgyOWVhMDdjZWY2N2VkN2EyYWY1ZWIxZmJjMjU4NzIwYzY1MTEzNmZlZQ=="));
        String md5Hex = PaygineSignature.signWith("md5-hex", "test", "1", "100", "643");
        String md5Raw = PaygineSignature.signWith("md5-raw", "test", "1", "100", "643");
        org.junit.jupiter.api.Assertions.assertNotEquals(sig, md5Hex);
        org.junit.jupiter.api.Assertions.assertNotEquals(md5Hex, md5Raw);
        org.junit.jupiter.api.Assertions.assertEquals(md5Hex,
                PaygineSignature.signWith("md5-hex", "test", "1", "100", "643"));
    }

    @Test
    void xmlCallbackSignatureExcludesSignatureTag() {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <order>
                <id>561</id>
                <state>REGISTERED</state>
                <inprogress>0</inprogress>
                <date>2014.07.10 15:07:45</date>
                <amount>100</amount>
                <currency>643</currency>
                <email>info@mail.ru</email>
                <phone>8911111111111</phone>
                <reference>1s23d333d333</reference>
                <description>Оплата товара ноутбук ASUS X55A</description>
                <url/>
                <signature>ZTBiMjk0NzBiMTcxYjUxMmQ2MzVjNTE5M2FiODNkZTk3N2FiZTFkMmQwNmY5YmEwZDdjYmYxODJmODMxMjdlYg==</signature>
                </order>
                """;
        var doc = PaygineXml.parse(xml).orElseThrow();
        assertTrue(PaygineXml.signatureValid(doc, "test"));
        assertEquals("561", PaygineXml.child(doc, "id"));
        assertEquals("REGISTERED", PaygineXml.child(doc, "state"));
    }

    @Test
    void fiscalNameStripsSeparators() {
        assertEquals("NADOO test", PaygineKubyshkaClient.sanitizeFiscalName("NADOO;test|"));
        assertEquals(100L, PaygineKubyshkaClient.toKopecks(new java.math.BigDecimal("1.00")));
    }
}
