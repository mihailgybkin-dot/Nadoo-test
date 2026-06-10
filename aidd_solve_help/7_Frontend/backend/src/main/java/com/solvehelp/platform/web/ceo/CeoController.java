package com.solvehelp.platform.web.ceo;

import com.solvehelp.platform.service.AdminDashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/** @deprecated Используйте {@code GET /admin/dashboard}. */
@RestController
@RequestMapping("/ceo")
@RequiredArgsConstructor
public class CeoController {

    private final AdminDashboardService adminDashboardService;

    @GetMapping("/dashboard")
    @PreAuthorize("hasAnyRole('ADMIN','CEO')")
    public ResponseEntity<Map<String, Object>> dashboard(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(adminDashboardService.getDashboard());
    }
}
