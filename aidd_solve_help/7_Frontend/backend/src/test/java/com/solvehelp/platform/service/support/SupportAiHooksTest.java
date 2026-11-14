package com.solvehelp.platform.service.support;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class SupportAiHooksTest {

    @Test
    void hooksAreNoOp() {
        SupportAiHooks hooks = new SupportAiHooks();
        UUID chatId = UUID.randomUUID();
        assertDoesNotThrow(() -> hooks.onUserMessage(chatId, UUID.randomUUID(), "hi", Map.of()));
        assertDoesNotThrow(() -> hooks.onSupportJoined(chatId, UUID.randomUUID()));
    }
}
