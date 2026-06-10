package com.solvehelp.platform.web.chat;

import com.solvehelp.platform.domain.ChatMessage;
import com.solvehelp.platform.domain.DealChat;
import com.solvehelp.platform.service.ChatService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/chats")
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;

    @PostMapping
    public ResponseEntity<Map<String, Object>> createOrGet(@AuthenticationPrincipal UUID userId,
                                                            @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        UUID familyPeer = parseUuid(body.get("family_peer_user_id"));
        if (familyPeer != null) {
            return chatService.getOrCreateFamilyChat(userId, familyPeer)
                    .map(c -> ResponseEntity.ok(chatToMap(c)))
                    .orElse(ResponseEntity.badRequest().build());
        }
        UUID rentalId = parseUuid(body.get("rental_listing_id"));
        UUID taskId = parseUuid(body.get("task_listing_id"));
        UUID responderId = parseUuid(body.get("responder_id"));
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
        List<Map<String, Object>> resp = list.stream()
                .map(m -> Map.<String, Object>of(
                        "id", m.getId().toString(),
                        "chat_id", m.getChatId().toString(),
                        "sender_id", m.getSenderId().toString(),
                        "body", m.getBody(),
                        "sent_at", m.getSentAt().toString()))
                .toList();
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
                .map(m -> ResponseEntity.status(201).body(Map.<String, Object>of(
                        "id", m.getId().toString(),
                        "chat_id", m.getChatId().toString(),
                        "sender_id", m.getSenderId().toString(),
                        "body", m.getBody(),
                        "sent_at", m.getSentAt().toString())))
                .orElse(ResponseEntity.badRequest().build());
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
        m.put("created_at", c.getCreatedAt().toString());
        return m;
    }
}
