package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.security.StaffPermissions.Permission;
import com.solvehelp.platform.service.AdminDashboardService;
import com.solvehelp.platform.service.PlatformMetricsService;
import com.solvehelp.platform.service.staff.StaffPermissionService;
import com.solvehelp.platform.service.support.SupportInboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/admin/dashboard")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('OWNER','TECH_COFOUNDER','ADMIN','MODERATOR','SUPPORT','CEO')")
public class AdminDashboardController {

    private static final List<String> QUEUE_KEYS = List.of(
            "listings_pending_count",
            "verification_pending_count");

    private final AdminDashboardService adminDashboardService;
    private final StaffPermissionService staffPermissionService;
    private final SupportInboxService supportInboxService;
    private final PlatformMetricsService platformMetricsService;

    /** Состав обзора зависит от роли: финансы — полный админ и CEO, очереди — модератор, обращения — поддержка. */
    @GetMapping
    public ResponseEntity<Map<String, Object>> dashboard() {
        Map<String, Object> full = adminDashboardService.getDashboard();
        Map<String, Object> out = new HashMap<>();
        if (staffPermissionService.has(Permission.DASHBOARD_FINANCE)) {
            out.putAll(full);
        } else if (staffPermissionService.has(Permission.DASHBOARD_QUEUES)) {
            for (String k : QUEUE_KEYS) {
                if (full.containsKey(k)) {
                    out.put(k, full.get(k));
                }
            }
        }
        if (staffPermissionService.has(Permission.INBOX_VIEW)) {
            out.put("inbox_open_count", supportInboxService.openCount());
        }
        staffPermissionService.currentRole().ifPresent(r -> out.put("role", r));
        return ResponseEntity.ok(out);
    }

    /** Обнуляет отображаемый оборот/комиссию с сейчас (ledger не удаляется). */
    @PostMapping("/metrics/reset")
    @PreAuthorize("hasAnyRole('OWNER','TECH_COFOUNDER')")
    public ResponseEntity<Map<String, Object>> resetMetrics() {
        return ResponseEntity.ok(platformMetricsService.resetMetricsCutoff());
    }
}
