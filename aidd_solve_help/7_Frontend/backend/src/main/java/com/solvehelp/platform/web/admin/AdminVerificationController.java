package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.service.AdminVerificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/admin/verification")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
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

    @PostMapping("/{id}/approve")
    public ResponseEntity<?> approve(@AuthenticationPrincipal UUID adminId, @PathVariable UUID id) {
        if (adminId == null) return ResponseEntity.status(401).build();
        return adminVerificationService.approve(adminId, id)
                .<ResponseEntity<?>>map(msg -> ResponseEntity.badRequest().body(Map.of("message", msg)))
                .orElse(ResponseEntity.ok(Map.of("ok", true)));
    }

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
