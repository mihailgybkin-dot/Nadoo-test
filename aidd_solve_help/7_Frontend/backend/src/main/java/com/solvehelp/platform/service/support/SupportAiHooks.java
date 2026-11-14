package com.solvehelp.platform.service.support;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * Заготовка под будущего ИИ-агента в чате поддержки.
 * Сейчас no-op — без внешних LLM-вызовов.
 */
@Component
public class SupportAiHooks {

    public void onUserMessage(UUID chatId, UUID messageId, String body, Map<String, Object> context) {
        // future: enqueue for AI assist when conversation.ai_assisted / policy allows
    }

    public void onSupportJoined(UUID chatId, UUID incidentId) {
        // future: optional briefing summary for human agent
    }
}
