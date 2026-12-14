package com.solvehelp.platform.web.staff;

import com.solvehelp.platform.security.RateLimitFilter;
import com.solvehelp.platform.security.StaffAuthDetails;
import com.solvehelp.platform.service.staff.StaffAccessException;
import com.solvehelp.platform.service.staff.StaffAuthService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Вход сотрудников админ-панели (отдельно от /auth пользователей, без VK ID). */
@RestController
@RequestMapping("/staff/auth")
@RequiredArgsConstructor
public class StaffAuthController {

    private final StaffAuthService staffAuthService;

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody(required = false) Map<String, Object> body,
                                   HttpServletRequest request) {
        try {
            StaffAuthService.LoginResult r = staffAuthService.login(
                    str(body, "email"),
                    str(body, "password"),
                    RateLimitFilter.clientKey(request),
                    request.getHeader("User-Agent"));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("staff_id", r.staff().getId().toString());
            out.put("access_token", r.accessToken());
            out.put("refresh_token", r.refreshToken());
            out.put("expires_in", r.expiresInSeconds());
            out.put("password_change_required", r.passwordChangeReason() != null || !r.staff().isActive());
            out.put("password_change_reason", r.passwordChangeReason());
            out.put("staff", staffAuthService.profile(r.staff()));
            return ResponseEntity.ok(out);
        } catch (StaffAccessException e) {
            return error(e);
        }
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(@RequestBody(required = false) Map<String, Object> body) {
        try {
            StaffAuthService.TokenPair p = staffAuthService.refresh(str(body, "refresh_token"));
            return ResponseEntity.ok(Map.of(
                    "access_token", p.accessToken(),
                    "refresh_token", p.refreshToken(),
                    "expires_in", p.expiresInSeconds()));
        } catch (StaffAccessException e) {
            return error(e);
        }
    }

    @GetMapping("/me")
    public ResponseEntity<?> me(@AuthenticationPrincipal UUID staffId) {
        if (staffId == null) {
            return unauthorized();
        }
        try {
            return ResponseEntity.ok(staffAuthService.me(staffId));
        } catch (StaffAccessException e) {
            return error(e);
        }
    }

    /** Задать свой пароль после одноразового или когда текущий старше 90 дней. */
    @PostMapping("/set-password")
    public ResponseEntity<?> setPassword(@AuthenticationPrincipal UUID staffId,
                                         @RequestBody(required = false) Map<String, Object> body) {
        if (staffId == null) {
            return unauthorized();
        }
        try {
            staffAuthService.setPassword(staffId, currentSessionId(), str(body, "password"));
            return ResponseEntity.ok(Map.of("ok", true, "staff", staffAuthService.me(staffId)));
        } catch (StaffAccessException e) {
            return error(e);
        }
    }

    @PostMapping("/change-password")
    public ResponseEntity<?> changePassword(@AuthenticationPrincipal UUID staffId,
                                            @RequestBody(required = false) Map<String, Object> body) {
        if (staffId == null) {
            return unauthorized();
        }
        try {
            String current = str(body, "current");
            if (current == null) {
                current = str(body, "current_password");
            }
            String next = str(body, "new");
            if (next == null) {
                next = str(body, "new_password");
            }
            staffAuthService.changePassword(staffId, currentSessionId(), current, next);
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (StaffAccessException e) {
            return error(e);
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(@AuthenticationPrincipal UUID staffId,
                                    @RequestBody(required = false) Map<String, Object> body) {
        staffAuthService.logout(staffId, currentSessionId(), str(body, "refresh_token"));
        return ResponseEntity.ok(Map.of("ok", true));
    }

    private static UUID currentSessionId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getDetails() instanceof StaffAuthDetails d) {
            return d.sessionId();
        }
        return null;
    }

    private static String str(Map<String, Object> body, String key) {
        if (body == null || body.get(key) == null) {
            return null;
        }
        return body.get(key).toString();
    }

    static ResponseEntity<Map<String, Object>> error(StaffAccessException e) {
        Map<String, Object> out = new LinkedHashMap<>(e.getExtra());
        out.put("error", e.getCode());
        out.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(out);
    }

    private static ResponseEntity<Map<String, Object>> unauthorized() {
        return ResponseEntity.status(401).body(Map.of("error", "unauthorized", "message", "Требуется авторизация"));
    }
}
