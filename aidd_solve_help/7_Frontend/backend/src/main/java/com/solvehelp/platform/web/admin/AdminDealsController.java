package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.service.AdminDealsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/admin/deals")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminDealsController {

    private final AdminDealsService adminDealsService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String deal_type,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(adminDealsService.list(status, deal_type, page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> detail(@PathVariable UUID id) {
        return adminDealsService.detail(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<Map<String, Object>> cancel(@AuthenticationPrincipal UUID adminId,
                                                      @PathVariable UUID id,
                                                      @RequestBody Map<String, String> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        String refund = body != null ? body.get("refund") : "full";
        String reason = body != null ? body.get("reason") : "";
        return adminDealsService.adminCancel(adminId, id, refund, reason)
                .map(d -> ResponseEntity.ok(AdminDealMapper.toDetail(d)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "message", "Не удалось отменить сделку. Укажите reason; проверьте статус.")));
    }

    @PostMapping("/{id}/complete")
    public ResponseEntity<Map<String, Object>> complete(@AuthenticationPrincipal UUID adminId,
                                                        @PathVariable UUID id,
                                                        @RequestBody Map<String, String> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        String reason = body != null ? body.get("reason") : "";
        return adminDealsService.adminComplete(adminId, id, reason)
                .map(d -> ResponseEntity.ok(AdminDealMapper.toDetail(d)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "message", "Не удалось завершить сделку. Укажите reason и проверьте тип/статус.")));
    }
}
