package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.service.StaffNotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/admin/notifications")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('OWNER','TECH_COFOUNDER','ADMIN','MODERATOR','SUPPORT','CEO')")
public class AdminStaffNotificationsController {

    private final StaffNotificationService staffNotificationService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @AuthenticationPrincipal UUID staffId,
            @RequestParam(defaultValue = "30") int limit) {
        return ResponseEntity.ok(staffNotificationService.listForStaff(staffId, limit));
    }

    @GetMapping("/unread-count")
    public ResponseEntity<Map<String, Object>> unread(@AuthenticationPrincipal UUID staffId) {
        return ResponseEntity.ok(Map.of("unread_count", staffNotificationService.unreadCount(staffId)));
    }

    @PostMapping("/{id}/read")
    public ResponseEntity<?> markRead(@AuthenticationPrincipal UUID staffId, @PathVariable UUID id) {
        return staffNotificationService.markRead(id, staffId)
                .<ResponseEntity<?>>map(n -> ResponseEntity.ok(Map.of("ok", true)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/read-all")
    public ResponseEntity<Map<String, Object>> markAll(@AuthenticationPrincipal UUID staffId) {
        int n = staffNotificationService.markAllRead(staffId);
        return ResponseEntity.ok(Map.of("ok", true, "marked", n));
    }
}
