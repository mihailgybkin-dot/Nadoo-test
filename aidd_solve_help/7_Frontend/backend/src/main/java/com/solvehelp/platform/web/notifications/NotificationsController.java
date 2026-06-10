package com.solvehelp.platform.web.notifications;

import com.solvehelp.platform.domain.AppNotification;
import com.solvehelp.platform.repository.AppNotificationRepository;
import com.solvehelp.platform.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/notifications")
@RequiredArgsConstructor
public class NotificationsController {

    private final AppNotificationRepository appNotificationRepository;
    private final NotificationService notificationService;

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<Map<String, Object>> resp = appNotificationRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(this::toMap)
                .toList();
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/unread-count")
    public ResponseEntity<Map<String, Object>> unreadCount(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        long n = appNotificationRepository.countByUserIdAndReadAtIsNull(userId);
        return ResponseEntity.ok(Map.of("count", n));
    }

    @PatchMapping("/{id}/read")
    public ResponseEntity<Void> markRead(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return notificationService.markRead(id, userId).isPresent()
                ? ResponseEntity.noContent().build()
                : ResponseEntity.notFound().build();
    }

    @PostMapping("/read-all")
    public ResponseEntity<Map<String, Object>> markAllRead(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        int n = notificationService.markAllRead(userId);
        return ResponseEntity.ok(Map.of("updated", n));
    }

    private Map<String, Object> toMap(AppNotification n) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", n.getId().toString());
        m.put("type", n.getType());
        m.put("title", n.getTitle());
        m.put("body", n.getBody());
        m.put("payload_json", n.getPayloadJson() != null ? n.getPayloadJson() : "");
        m.put("read_at", n.getReadAt() != null ? n.getReadAt().toString() : null);
        m.put("created_at", n.getCreatedAt().toString());
        return m;
    }
}
