package com.solvehelp.platform.web;

import com.solvehelp.platform.domain.ClientErrorReport;
import com.solvehelp.platform.service.ClientErrorReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/**
 * Приём клиентских ошибок (UI crash / unhandledrejection).
 * Доступен без авторизации; если JWT есть — привязываем user_id.
 */
@RestController
@RequestMapping("/client-errors")
@RequiredArgsConstructor
public class ClientErrorController {

    private final ClientErrorReportService clientErrorReportService;

    @PostMapping
    public ResponseEntity<Map<String, Object>> report(
            @AuthenticationPrincipal UUID userId,
            @RequestBody Map<String, Object> body) {
        if (body == null || body.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "body_required",
                    "message", "Укажите message ошибки."));
        }
        String message = str(body.get("message"));
        if (message == null || message.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "message_required",
                    "message", "Укажите message ошибки."));
        }
        String source = str(body.get("source"));
        String stack = str(body.get("stack"));
        String pageUrl = str(body.get("page_url"));
        if (pageUrl == null) {
            pageUrl = str(body.get("url"));
        }
        String userAgent = str(body.get("user_agent"));
        String meta = null;
        Object metaObj = body.get("client_meta");
        if (metaObj == null) {
            metaObj = body.get("meta");
        }
        if (metaObj != null) {
            meta = metaObj instanceof String s ? s : String.valueOf(metaObj);
        }

        ClientErrorReport saved = clientErrorReportService.report(
                userId, source, message, stack, pageUrl, userAgent, meta);
        return ResponseEntity.status(201).body(Map.of(
                "id", saved.getId().toString(),
                "status", saved.getStatus(),
                "occurrence_count", saved.getOccurrenceCount(),
                "deduped", saved.getOccurrenceCount() > 1));
    }

    private static String str(Object o) {
        if (o == null) {
            return null;
        }
        String s = o.toString().trim();
        return s.isEmpty() ? null : s;
    }
}
