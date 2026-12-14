package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.service.SecurityEventService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/admin/security")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('OWNER','TECH_COFOUNDER','ADMIN')")
public class AdminSecurityController {

    private final SecurityEventService securityEventService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(required = false, defaultValue = "open") String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(securityEventService.list(status, page, size));
    }

    @GetMapping("/open-count")
    public ResponseEntity<Map<String, Object>> openCount() {
        return ResponseEntity.ok(Map.of("open_count", securityEventService.openCount()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> detail(@PathVariable UUID id) {
        return securityEventService.detail(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/seen")
    public ResponseEntity<?> markSeen(@PathVariable UUID id) {
        if (!securityEventService.markSeen(id)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/{id}/resolve")
    public ResponseEntity<?> resolve(@AuthenticationPrincipal UUID adminId,
                                     @PathVariable UUID id,
                                     @RequestBody(required = false) Map<String, String> body) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        String note = body != null ? body.get("note") : null;
        if (!securityEventService.resolve(adminId, id, note)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
