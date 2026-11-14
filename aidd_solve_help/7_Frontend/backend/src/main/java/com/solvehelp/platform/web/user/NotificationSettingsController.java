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
                        "push_enabled", n.getPushEnabled() != null && n.getPushEnabled())))
                .orElse(ResponseEntity.ok(Map.of("push_enabled", true)));
    }

    @PutMapping
    public ResponseEntity<Void> put(@AuthenticationPrincipal UUID userId,
                                    @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        NotificationSettings n = notificationSettingsRepository.findById(userId)
                .orElse(NotificationSettings.builder().userId(userId).build());
        if (body.containsKey("push_enabled")) n.setPushEnabled(Boolean.TRUE.equals(body.get("push_enabled")));
        // Telegram removed from product — ignore legacy keys if clients still send them.
        notificationSettingsRepository.save(n);
        return ResponseEntity.ok().build();
    }
}
