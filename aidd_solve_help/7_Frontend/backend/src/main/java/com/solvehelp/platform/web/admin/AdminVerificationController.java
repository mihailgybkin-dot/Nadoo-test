package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.service.AdminVerificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/admin/verification")
@RequiredArgsConstructor
@PreAuthorize("@staffPermissionService.has('VERIFICATION_VIEW')")
public class AdminVerificationController {

    private final AdminVerificationService adminVerificationService;

    @GetMapping("/queue")
    public ResponseEntity<List<Map<String, Object>>> queue(
            @RequestParam(defaultValue = "pending") String status) {
        return ResponseEntity.ok(adminVerificationService.queue(status));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> detail(@PathVariable UUID id) {
        return adminVerificationService.detail(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<org.springframework.core.io.Resource> file(
            @PathVariable UUID id,
            @RequestParam(value = "index", defaultValue = "0") int index) {
        return adminVerificationService.fileResource(id, index)
                .map(fr -> ResponseEntity.ok()
                        .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                        .contentType(fr.mediaType())
                        .body(fr.resource()))
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * Одобрение. Тело: last_name, first_name, middle_name, passport_series, passport_number.
     * Аккаунт подтверждается сразу, снимок удаляется через сутки.
     */
    @PreAuthorize("@staffPermissionService.has('VERIFICATION_DECIDE')")
    @PostMapping("/{id}/approve")
    public ResponseEntity<?> approve(@AuthenticationPrincipal UUID adminId,
                                     @PathVariable UUID id,
                                     @RequestBody(required = false) Map<String, String> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        return decision(adminVerificationService.approve(
                adminId, id,
                field(body, "last_name"),
                field(body, "first_name"),
                field(body, "middle_name"),
                field(body, "passport_series"),
                field(body, "passport_number")));
    }

    /** Исправление реквизитов, пока снимок ещё не удалён. */
    @PreAuthorize("@staffPermissionService.has('VERIFICATION_DECIDE')")
    @PostMapping("/{id}/correct")
    public ResponseEntity<?> correct(@AuthenticationPrincipal UUID adminId,
                                     @PathVariable UUID id,
                                     @RequestBody(required = false) Map<String, String> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        return decision(adminVerificationService.correct(
                adminId, id,
                field(body, "last_name"),
                field(body, "first_name"),
                field(body, "middle_name"),
                field(body, "passport_series"),
                field(body, "passport_number")));
    }

    private static ResponseEntity<?> decision(AdminVerificationService.Decision result) {
        if (!result.ok()) {
            return ResponseEntity.badRequest().body(Map.of("message", result.error()));
        }
        Map<String, Object> ok = new HashMap<>();
        ok.put("ok", true);
        if (result.filesPurgeAt() != null) {
            ok.put("files_purge_at", result.filesPurgeAt().toString());
        }
        return ResponseEntity.ok(ok);
    }

    private static String field(Map<String, String> body, String key) {
        return body != null ? body.get(key) : null;
    }

    @PreAuthorize("@staffPermissionService.has('VERIFICATION_DECIDE')")
    @PostMapping("/{id}/reject")
    public ResponseEntity<Void> reject(@AuthenticationPrincipal UUID adminId,
                                       @PathVariable UUID id,
                                       @RequestBody(required = false) Map<String, String> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        String reason = body != null ? body.get("reason") : "";
        return adminVerificationService.reject(adminId, id, reason)
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().build();
    }
}
