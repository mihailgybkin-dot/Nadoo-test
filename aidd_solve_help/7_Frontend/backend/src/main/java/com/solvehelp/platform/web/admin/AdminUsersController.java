package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.service.AdminUserDossierService;
import com.solvehelp.platform.service.AdminUsersService;
import com.solvehelp.platform.service.AdminVerificationService;
import com.solvehelp.platform.service.DossierAccessService;
import com.solvehelp.platform.security.StaffPermissions;
import com.solvehelp.platform.service.staff.StaffPermissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/admin/users")
@RequiredArgsConstructor
@PreAuthorize("@staffPermissionService.has('USERS_VIEW')")
public class AdminUsersController {

    /** Поля карточки, которые не показываются роли без USERS_VIEW_FULL (поддержка). */
    private static final List<String> LIMITED_CARD_HIDDEN = List.of("balance_rub", "vk_user_id", "verification_level");

    private final AdminUsersService adminUsersService;
    private final AdminVerificationService adminVerificationService;
    private final AdminUserDossierService adminUserDossierService;
    private final DossierAccessService dossierAccessService;
    private final StaffPermissionService staffPermissionService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(required = false) String query,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Map<String, Object> out = adminUsersService.list(query, page, size);
        if (!staffPermissionService.has(StaffPermissions.Permission.USERS_VIEW_FULL)
                && out.get("items") instanceof List<?> items) {
            out.put("items", items.stream().map(AdminUsersController::limitCard).toList());
        }
        return ResponseEntity.ok(out);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> detail(@PathVariable UUID id) {
        boolean full = staffPermissionService.has(StaffPermissions.Permission.USERS_VIEW_FULL);
        return adminUsersService.detail(id)
                .map(m -> full ? m : limitCard(m))
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> limitCard(Object raw) {
        Map<String, Object> m = new HashMap<>((Map<String, Object>) raw);
        LIMITED_CARD_HIDDEN.forEach(m::remove);
        return m;
    }

    @PreAuthorize("@staffPermissionService.has('USERS_VIEW_FULL')")
    @GetMapping("/{id}/verification/history")
    public ResponseEntity<List<Map<String, Object>>> verificationHistory(@PathVariable UUID id) {
        if (adminUsersService.detail(id).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(adminVerificationService.userHistory(id));
    }

    /**
     * ZIP-досье: отчёт + верификация + пакет chargeback (оферта/IP, таймлайн, чат, фото, платежи).
     */
    @PreAuthorize("@staffPermissionService.has('USERS_DOSSIER')")
    @GetMapping("/{id}/dossier-export")
    public ResponseEntity<byte[]> dossierExport(
            @AuthenticationPrincipal UUID adminId,
            @PathVariable UUID id,
            @RequestHeader(value = "X-Dossier-Key", required = false) String dossierKey) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        dossierAccessService.assertCanExport(adminId, dossierKey);
        var zipOpt = adminUserDossierService.buildZip(adminId, id);
        if (zipOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        AdminUserDossierService.DossierZip zip = zipOpt.get();
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(zip.filename(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType("application/zip"))
                .body(zip.bytes());
    }

    @PreAuthorize("@staffPermissionService.has('USERS_SUSPEND')")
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

    @PreAuthorize("@staffPermissionService.has('USERS_SUSPEND')")
    @PostMapping("/{id}/reactivate")
    public ResponseEntity<?> reactivate(@AuthenticationPrincipal UUID adminId, @PathVariable UUID id) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        return adminUsersService.reactivate(adminId, id)
                ? ResponseEntity.ok(Map.of("ok", true))
                : ResponseEntity.badRequest().body(Map.of("error", "reactivate_failed"));
    }

    /**
     * Раньше назначал USER | CEO | ADMIN из карточки пользователя. Теперь всегда 403:
     * доступы сотрудников выдаются в разделе «Сотрудники» (/admin/staff).
     */
    @PreAuthorize("hasAnyRole('OWNER','TECH_COFOUNDER','ADMIN')")
    @PutMapping("/{id}/role")
    public ResponseEntity<?> setRole(@AuthenticationPrincipal UUID adminId,
                                     @PathVariable UUID id,
                                     @RequestBody Map<String, Object> body) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        String role = body != null && body.get("role") != null ? body.get("role").toString() : "";
        String err = adminUsersService.setRole(adminId, id, role);
        if (err == null) {
            return ResponseEntity.ok(Map.of("ok", true, "role", role.trim().toUpperCase()));
        }
        return switch (err) {
            case AdminUsersService.ERR_STAFF_SECTION_ONLY -> ResponseEntity.status(403).body(Map.of(
                    "error", err, "message",
                    "Роли админ-панели больше не назначаются в карточке пользователя. "
                            + "Выдайте доступ в разделе «Сотрудники»."));
            case "forbidden_owner_only" -> ResponseEntity.status(403).body(Map.of(
                    "error", err, "message", "Назначать роли может только владелец платформы"));
            case "cannot_change_own_role" -> ResponseEntity.badRequest().body(Map.of(
                    "error", err, "message", "Нельзя изменить свою роль"));
            case "cannot_change_owner" -> ResponseEntity.badRequest().body(Map.of(
                    "error", err, "message", "Нельзя изменить роль владельца платформы"));
            case "invalid_role" -> ResponseEntity.badRequest().body(Map.of(
                    "error", err, "message", "Допустимые роли: USER, CEO, ADMIN"));
            case "not_found" -> ResponseEntity.notFound().build();
            default -> ResponseEntity.status(401).body(Map.of("error", err));
        };
    }
}
