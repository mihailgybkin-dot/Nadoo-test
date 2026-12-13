package com.solvehelp.platform.web.chat;

import com.solvehelp.platform.domain.ChatMessage;
import com.solvehelp.platform.domain.DealChat;
import com.solvehelp.platform.domain.SupportIncident;
import com.solvehelp.platform.service.ChatService;
import com.solvehelp.platform.service.DisciplineService;
import com.solvehelp.platform.service.support.SupportInboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/chats")
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;
    private final SupportInboxService supportInboxService;
    private final DisciplineService disciplineService;

    /** Явный вход в личный чат поддержки (кабинет / «Написать в поддержку»). */
    @PostMapping("/support")
    public ResponseEntity<Map<String, Object>> openSupport(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return openPersonalSupport(userId);
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> createOrGet(@AuthenticationPrincipal UUID userId,
                                                            @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (isSupportChatRequest(body)) {
            return openPersonalSupport(userId);
        }
        UUID familyPeer = parseUuid(body.get("family_peer_user_id"));
        if (familyPeer != null) {
            return chatService.getOrCreateFamilyChat(userId, familyPeer)
                    .map(c -> ResponseEntity.ok(chatToMap(c)))
                    .orElse(ResponseEntity.badRequest().build());
        }
        UUID rentalId = parseUuid(body.get("rental_listing_id"));
        UUID taskId = parseUuid(body.get("task_listing_id"));
        UUID responderId = parseUuid(body.get("responder_id"));
        if (taskId != null && responderId != null && userId.equals(responderId)) {
            Optional<String> blocked = disciplineService.taskBlockReason(responderId);
            if (blocked.isPresent()) {
                Map<String, Object> err = new HashMap<>();
                err.put("error", DisciplineService.ERR_DISCIPLINE_BLOCKED);
                err.put("message", blocked.get());
                return ResponseEntity.badRequest().body(err);
            }
        }
        return chatService.getOrCreateChat(userId, rentalId, taskId, responderId)
                .map(c -> ResponseEntity.ok(chatToMap(c)))
                .orElse(ResponseEntity.badRequest().build());
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<DealChat> chats = chatService.findChatsForUser(userId);
        List<Map<String, Object>> resp = chats.stream().map(c -> {
            Map<String, Object> m = chatToMap(c);
            chatService.getChatSummary(c.getId(), userId).ifPresent(sum -> {
                Object pn = sum.get("peer_display_name");
                if (pn != null) m.put("peer_display_name", pn);
                m.put("support_needed", sum.get("support_needed"));
                m.put("chat_kind", sum.get("chat_kind"));
            });
            return m;
        }).toList();
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/{chatId}")
    public ResponseEntity<Map<String, Object>> getOne(@AuthenticationPrincipal UUID userId,
                                                       @PathVariable UUID chatId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return chatService.getChatSummary(chatId, userId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{chatId}/messages")
    public ResponseEntity<List<Map<String, Object>>> messages(@AuthenticationPrincipal UUID userId,
                                                               @PathVariable UUID chatId,
                                                               @RequestParam(required = false) String after) {
        if (userId == null) return ResponseEntity.status(401).build();
        Instant afterInstant = parseInstant(after);
        List<ChatMessage> list = chatService.getMessages(chatId, userId, afterInstant);
        List<Map<String, Object>> resp = list.stream().map(ChatController::messageToMap).toList();
        return ResponseEntity.ok(resp);
    }

    @PostMapping("/{chatId}/messages")
    public ResponseEntity<Map<String, Object>> sendMessage(@AuthenticationPrincipal UUID userId,
                                                            @PathVariable UUID chatId,
                                                            @RequestBody Map<String, String> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String b = body != null ? body.get("body") : null;
        if (b == null) return ResponseEntity.badRequest().build();
        return chatService.sendMessage(chatId, userId, b)
                .map(m -> ResponseEntity.status(201).body(messageToMap(m)))
                .orElse(ResponseEntity.badRequest().build());
    }

    @PostMapping("/{chatId}/summon-support")
    public ResponseEntity<?> summonSupport(@AuthenticationPrincipal UUID userId,
                                           @PathVariable UUID chatId,
                                           @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        UUID dealId = body != null ? parseUuid(body.get("deal_id")) : null;
        return chatService.summonSupport(userId, chatId, dealId)
                .<ResponseEntity<?>>map(inc -> ResponseEntity.ok(incidentBrief(inc)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "summon_failed",
                        "message", "Не удалось вызвать поддержку.")));
    }

    @PostMapping("/withdraw-task-response")
    public ResponseEntity<Void> withdrawTaskResponse(@AuthenticationPrincipal UUID userId,
                                                     @RequestBody Map<String, Object> body) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        UUID taskListingId = parseUuid(body != null ? body.get("task_listing_id") : null);
        if (taskListingId == null) {
            return ResponseEntity.badRequest().build();
        }
        return switch (chatService.withdrawTaskResponse(userId, taskListingId)) {
            case OK -> ResponseEntity.noContent().build();
            case NOT_FOUND -> ResponseEntity.notFound().build();
            case CONFLICT -> ResponseEntity.status(409).build();
        };
    }

    private ResponseEntity<Map<String, Object>> openPersonalSupport(UUID userId) {
        return supportInboxService.ensureSupportChatAndIncident(userId)
                .map(created -> {
                    Map<String, Object> resp = new HashMap<>();
                    UUID chatId = parseUuid(created.get("chat_id"));
                    if (chatId != null) {
                        chatService.getChatIfParticipant(chatId, userId)
                                .ifPresent(c -> resp.putAll(chatToMap(c)));
                        chatService.getChatSummary(chatId, userId).ifPresent(resp::putAll);
                    }
                    resp.put("id", created.get("id") != null ? created.get("id") : created.get("chat_id"));
                    resp.put("chat_id", created.get("chat_id"));
                    resp.put("incident_id", created.get("incident_id"));
                    resp.put("incident", created.get("incident"));
                    return ResponseEntity.ok(resp);
                })
                .orElse(ResponseEntity.badRequest().build());
    }

    private static boolean isSupportChatRequest(Map<String, Object> body) {
        if (body == null) return false;
        return Boolean.TRUE.equals(body.get("support"))
                || Boolean.TRUE.equals(body.get("support_chat"))
                || "true".equalsIgnoreCase(String.valueOf(body.get("support")))
                || "true".equalsIgnoreCase(String.valueOf(body.get("support_chat")));
    }

    private static Map<String, Object> messageToMap(ChatMessage m) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", m.getId().toString());
        map.put("chat_id", m.getChatId().toString());
        map.put("sender_id", m.getSenderId().toString());
        map.put("sender_role", m.getSenderRole() != null ? m.getSenderRole() : ChatService.ROLE_USER);
        map.put("body", m.getBody());
        map.put("sent_at", m.getSentAt().toString());
        if (ChatService.ROLE_SUPPORT.equals(m.getSenderRole())) {
            map.put("display_as", "Поддержка Nadoo");
        } else if (ChatService.ROLE_SYSTEM.equals(m.getSenderRole())) {
            map.put("display_as", "Система");
        }
        return map;
    }

    private static Map<String, Object> incidentBrief(SupportIncident inc) {
        Map<String, Object> m = new HashMap<>();
        m.put("incident_id", inc.getId().toString());
        m.put("chat_id", inc.getChatId() != null ? inc.getChatId().toString() : null);
        m.put("deal_id", inc.getDealId() != null ? inc.getDealId().toString() : null);
        m.put("status", inc.getStatus());
        m.put("incident_type", inc.getIncidentType());
        m.put("title", inc.getTitle());
        return m;
    }

    private static UUID parseUuid(Object o) {
        if (o == null) return null;
        String s = o instanceof String ? (String) o : String.valueOf(o);
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Instant parseInstant(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Instant.parse(raw.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static Map<String, Object> chatToMap(DealChat c) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", c.getId().toString());
        m.put("rental_listing_id", c.getRentalListingId() != null ? c.getRentalListingId().toString() : null);
        m.put("task_listing_id", c.getTaskListingId() != null ? c.getTaskListingId().toString() : null);
        m.put("responder_id", c.getResponderId() != null ? c.getResponderId().toString() : null);
        m.put("family_parent_id", c.getFamilyParentId() != null ? c.getFamilyParentId().toString() : null);
        m.put("family_child_id", c.getFamilyChildId() != null ? c.getFamilyChildId().toString() : null);
        m.put("support_requester_id",
                c.getSupportRequesterId() != null ? c.getSupportRequesterId().toString() : null);
        m.put("support_needed", c.isSupportNeeded());
        m.put("linked_deal_id", c.getLinkedDealId() != null ? c.getLinkedDealId().toString() : null);
        m.put("ai_assisted", c.isAiAssisted());
        m.put("chat_kind", ChatService.resolveChatKind(c));
        m.put("created_at", c.getCreatedAt().toString());
        return m;
    }
}
