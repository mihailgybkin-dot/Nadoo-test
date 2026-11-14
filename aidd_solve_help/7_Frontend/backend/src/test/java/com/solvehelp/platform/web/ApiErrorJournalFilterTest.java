package com.solvehelp.platform.web;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiErrorJournalFilterTest {

    @Test
    void readsUserMessageFromJsonError() {
        byte[] body = """
                {"error":"bind_failed","message":"Платёжный сервис сейчас недоступен. Попробуйте ещё раз через минуту."}
                """.getBytes(StandardCharsets.UTF_8);
        String message = ApiErrorJournalFilter.userMessage(body, 503, "POST", "/wallet/card/bind", null);
        assertEquals(
                "Платёжный сервис сейчас недоступен. Попробуйте ещё раз через минуту.",
                message);
    }

    @Test
    void fallsBackToStatusLineWhenBodyIsHtml() {
        byte[] body = "<html><body>Bad Gateway</body></html>".getBytes(StandardCharsets.UTF_8);
        String message = ApiErrorJournalFilter.userMessage(body, 502, "GET", "/wallet/cards", null);
        assertTrue(message.contains("502"));
        assertTrue(message.contains("/wallet/cards"));
    }
}
