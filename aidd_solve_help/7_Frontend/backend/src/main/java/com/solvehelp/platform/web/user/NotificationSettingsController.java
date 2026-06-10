package com.solvehelp.platform.web.user;

import com.solvehelp.platform.domain.NotificationSettings;
import com.solvehelp.platform.repository.NotificationSettingsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/users/me/notification-settings")
@RequiredArgsConstructor
public class NotificationSettingsController {

    private final NotificationSettingsRepository notificationSettingsRepository;

    @GetMapping
    public ResponseEntity<Map<String, Object>> get(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return notificationSettingsRepository.findById(userId)
                .map(n -> ResponseEntity.ok(Map.<String, Object>of(
                        "push_enabled", n.getPushEnabled() != null && n.getPushEnabled(),
                        "telegram_enabled", n.getTelegramEnabled() != null && n.getTelegramEnabled(),
                        "telegram_chat_id", n.getTelegramChatId() != null ? n.getTelegramChatId() : "")))
                .orElse(ResponseEntity.ok(Map.of("push_enabled", true, "telegram_enabled", false, "telegram_chat_id", "")));
    }

    @PutMapping
    public ResponseEntity<Void> put(@AuthenticationPrincipal UUID userId,
                                    @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        NotificationSettings n = notificationSettingsRepository.findById(userId)
                .orElse(NotificationSettings.builder().userId(userId).build());
        if (body.containsKey("push_enabled")) n.setPushEnabled(Boolean.TRUE.equals(body.get("push_enabled")));
        if (body.containsKey("telegram_enabled")) n.setTelegramEnabled(Boolean.TRUE.equals(body.get("telegram_enabled")));
        if (body.containsKey("telegram_chat_id")) n.setTelegramChatId((String) body.get("telegram_chat_id"));
        notificationSettingsRepository.save(n);
        return ResponseEntity.ok().build();
    }
}
