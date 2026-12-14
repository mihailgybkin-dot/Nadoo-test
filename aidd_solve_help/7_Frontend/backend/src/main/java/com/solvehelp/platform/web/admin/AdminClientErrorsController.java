package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.service.ClientErrorReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/admin/errors")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('OWNER','TECH_COFOUNDER','ADMIN')")
public class AdminClientErrorsController {

    private final ClientErrorReportService clientErrorReportService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(required = false, defaultValue = "open") String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(clientErrorReportService.list(status, page, size));
    }

    @GetMapping("/open-count")
    public ResponseEntity<Map<String, Object>> openCount() {
        return ResponseEntity.ok(Map.of("open_count", clientErrorReportService.openCount()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> detail(@PathVariable UUID id) {
        return clientErrorReportService.detail(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/seen")
    public ResponseEntity<?> markSeen(@PathVariable UUID id) {
        if (!clientErrorReportService.markSeen(id)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/resolve-batch")
    public ResponseEntity<?> resolveBatch(@AuthenticationPrincipal UUID adminId,
                                          @RequestBody(required = false) Map<String, Object> body) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        List<UUID> ids = parseIds(body);
        Object noteRaw = body != null ? body.get("note") : null;
        String note = noteRaw instanceof String s ? s : null;
        int resolved = clientErrorReportService.resolveMany(adminId, ids, note);
        return ResponseEntity.ok(Map.of("ok", true, "resolved", resolved));
    }

    @PostMapping("/{id}/resolve")
    public ResponseEntity<?> resolve(@AuthenticationPrincipal UUID adminId,
                                     @PathVariable UUID id,
                                     @RequestBody(required = false) Map<String, String> body) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        String note = body != null ? body.get("note") : null;
        if (!clientErrorReportService.resolve(adminId, id, note)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    private static List<UUID> parseIds(Map<String, Object> body) {
        if (body == null || !(body.get("ids") instanceof List<?> raw)) {
            return List.of();
        }
        List<UUID> ids = new ArrayList<>();
        for (Object item : raw) {
            if (item == null) {
                continue;
            }
            try {
                ids.add(UUID.fromString(String.valueOf(item).trim()));
            } catch (IllegalArgumentException ignored) {
                // пропускаем битые id
            }
        }
        return ids;
    }
}
