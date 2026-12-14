package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.service.staff.StaffPermissionService;
import com.solvehelp.platform.service.support.SupportInboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/admin/inbox")
@RequiredArgsConstructor
@PreAuthorize("@staffPermissionService.has('INBOX_VIEW')")
public class AdminInboxController {

    private final SupportInboxService supportInboxService;
    private final StaffPermissionService staffPermissionService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(supportInboxService.listInbox(status, type, page, size));
    }

    @GetMapping("/open-count")
    public ResponseEntity<Map<String, Object>> openCount() {
        return ResponseEntity.ok(Map.of("open_count", supportInboxService.openCount()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> detail(@PathVariable UUID id) {
        return supportInboxService.detail(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PreAuthorize("@staffPermissionService.has('INBOX_ACT')")
    @PostMapping("/{id}/messages")
    public ResponseEntity<?> reply(@AuthenticationPrincipal UUID adminId,
                                   @PathVariable UUID id,
                                   @RequestBody Map<String, String> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        String text = body != null ? body.get("body") : null;
        if (text == null || text.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "body_required",
                    "message", "Укажите body сообщения."));
        }
        return supportInboxService.adminReply(adminId, id, text)
                .<ResponseEntity<?>>map(m -> {
                    Map<String, Object> resp = new HashMap<>();
                    resp.put("id", m.getId().toString());
                    resp.put("chat_id", m.getChatId().toString());
                    resp.put("sender_id", m.getSenderId().toString());
                    resp.put("sender_role", m.getSenderRole());
                    resp.put("display_as", "Поддержка Nadoo");
                    resp.put("body", m.getBody());
                    resp.put("sent_at", m.getSentAt().toString());
                    return ResponseEntity.status(201).body(resp);
                })
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "reply_failed",
                        "message", "Не удалось отправить ответ. Проверьте инцидент и chat_id.")));
    }

    @PreAuthorize("@staffPermissionService.has('INBOX_ACT')")
    @PostMapping("/{id}/actions")
    public ResponseEntity<?> action(@AuthenticationPrincipal UUID adminId,
                                    @PathVariable UUID id,
                                    @RequestBody Map<String, Object> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        String action = body != null && body.get("action") != null ? body.get("action").toString() : null;
        if (action == null || action.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "action_required",
                    "message", "Укажите action."));
        }
        if (!staffPermissionService.canRunInboxAction(action)) {
            return ResponseEntity.status(403).body(Map.of(
                    "error", "forbidden",
                    "message", "Это действие доступно только администратору."));
        }
        return supportInboxService.adminPlaybook(adminId, id, action, body)
                .<ResponseEntity<?>>map(r -> Boolean.TRUE.equals(r.get("ok"))
                        ? ResponseEntity.ok(r)
                        : ResponseEntity.badRequest().body(r))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "action_failed",
                        "message", "Не удалось выполнить действие.")));
    }
}
