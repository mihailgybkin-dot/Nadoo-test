package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.service.staff.StaffAccessException;
import com.solvehelp.platform.service.staff.StaffInviteService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Раздел «Сотрудники». Видят владелец и технический сооснователь;
 * кто кем может управлять — проверяет {@link StaffInviteService}.
 */
@RestController
@RequestMapping("/admin/staff")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('OWNER','TECH_COFOUNDER')")
public class StaffAdminController {

    private final StaffInviteService staffInviteService;

    @GetMapping
    public ResponseEntity<?> list(@AuthenticationPrincipal UUID actorId,
                                  @RequestParam(required = false) String role,
                                  @RequestParam(required = false) String status,
                                  @RequestParam(required = false) String query) {
        return run(() -> staffInviteService.list(actorId, role, status, query), 200);
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> get(@AuthenticationPrincipal UUID actorId, @PathVariable UUID id) {
        return run(() -> staffInviteService.get(actorId, id), 200);
    }

    /** Создать доступ: {display_name, email, role}. Письмо с одноразовым паролем уходит сразу. */
    @PostMapping
    public ResponseEntity<?> create(@AuthenticationPrincipal UUID actorId,
                                    @RequestBody(required = false) Map<String, Object> body) {
        String name = str(body, "display_name");
        if (name == null) {
            name = str(body, "name");
        }
        String finalName = name;
        return run(() -> staffInviteService.create(actorId, finalName, str(body, "email"), str(body, "role")), 201);
    }

    @PostMapping("/{id}/resend-invite")
    public ResponseEntity<?> resend(@AuthenticationPrincipal UUID actorId, @PathVariable UUID id) {
        return run(() -> staffInviteService.resendInvite(actorId, id), 200);
    }

    @PutMapping("/{id}/role")
    public ResponseEntity<?> setRole(@AuthenticationPrincipal UUID actorId,
                                     @PathVariable UUID id,
                                     @RequestBody(required = false) Map<String, Object> body) {
        return run(() -> staffInviteService.setRole(actorId, id, str(body, "role")), 200);
    }

    @PostMapping("/{id}/reset-password")
    public ResponseEntity<?> resetPassword(@AuthenticationPrincipal UUID actorId, @PathVariable UUID id) {
        return run(() -> staffInviteService.resetPassword(actorId, id), 200);
    }

    @PostMapping("/{id}/disable")
    public ResponseEntity<?> disable(@AuthenticationPrincipal UUID actorId,
                                     @PathVariable UUID id,
                                     @RequestBody(required = false) Map<String, Object> body) {
        return run(() -> staffInviteService.disable(actorId, id, str(body, "reason")), 200);
    }

    @PostMapping("/{id}/enable")
    public ResponseEntity<?> enable(@AuthenticationPrincipal UUID actorId, @PathVariable UUID id) {
        return run(() -> staffInviteService.enable(actorId, id), 200);
    }

    private static ResponseEntity<?> run(Supplier<Map<String, Object>> action, int okStatus) {
        try {
            return ResponseEntity.status(okStatus).body(action.get());
        } catch (StaffAccessException e) {
            Map<String, Object> out = new LinkedHashMap<>(e.getExtra());
            out.put("error", e.getCode());
            out.put("message", e.getMessage());
            return ResponseEntity.status(e.getStatus()).body(out);
        }
    }

    private static String str(Map<String, Object> body, String key) {
        if (body == null || body.get(key) == null) {
            return null;
        }
        return body.get(key).toString();
    }
}
