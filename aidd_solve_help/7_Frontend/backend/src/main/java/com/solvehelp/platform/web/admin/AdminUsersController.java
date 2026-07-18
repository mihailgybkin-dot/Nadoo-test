package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.service.AdminUsersService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/admin/users")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminUsersController {

    private final AdminUsersService adminUsersService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(required = false) String query,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(adminUsersService.list(query, page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> detail(@PathVariable UUID id) {
        return adminUsersService.detail(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/suspend")
    public ResponseEntity<?> suspend(@AuthenticationPrincipal UUID adminId,
                                     @PathVariable UUID id,
                                     @RequestBody(required = false) Map<String, Object> body) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        String reason = body != null && body.get("reason") != null ? body.get("reason").toString() : "";
        return adminUsersService.suspend(adminId, id, reason)
                ? ResponseEntity.ok(Map.of("ok", true))
                : ResponseEntity.badRequest().body(Map.of("error", "suspend_failed"));
    }

    @PostMapping("/{id}/reactivate")
    public ResponseEntity<?> reactivate(@AuthenticationPrincipal UUID adminId, @PathVariable UUID id) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        return adminUsersService.reactivate(adminId, id)
                ? ResponseEntity.ok(Map.of("ok", true))
                : ResponseEntity.badRequest().body(Map.of("error", "reactivate_failed"));
    }
}
