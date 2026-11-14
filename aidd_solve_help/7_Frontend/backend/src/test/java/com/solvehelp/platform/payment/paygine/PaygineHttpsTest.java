package com.solvehelp.platform.payment.paygine;

import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.SocketTimeoutException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaygineHttpsTest {

    @Test
    void connectTimeoutIsDetected() {
        assertTrue(PaygineHttps.isConnectFailure(new SocketTimeoutException("Connect timed out")));
        assertTrue(PaygineHttps.isConnectFailure(new ConnectException("Connection refused")));
        assertFalse(PaygineHttps.isConnectFailure(new IllegalStateException("bad xml")));
        assertTrue(PaygineHttps.humanize(new SocketTimeoutException("Connect timed out"))
                .contains("таймаут"));
    }

    @Test
    void readsChunkedXmlBody() throws Exception {
        String c1 = "<error><code>109</code>";
        String c2 = "</error>";
        String raw = "HTTP/1.1 200 OK\r\n"
                + "Transfer-Encoding: chunked\r\n"
                + "\r\n"
                + Integer.toHexString(c1.length()) + "\r\n"
                + c1 + "\r\n"
                + Integer.toHexString(c2.length()) + "\r\n"
                + c2 + "\r\n"
                + "0\r\n"
                + "\r\n";
        String body = PaygineHttps.readHttpBody(new java.io.ByteArrayInputStream(
                raw.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        org.junit.jupiter.api.Assertions.assertEquals(c1 + c2, body);
    }
}
