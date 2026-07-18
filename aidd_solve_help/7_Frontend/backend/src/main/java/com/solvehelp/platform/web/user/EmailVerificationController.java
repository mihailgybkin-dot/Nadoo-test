package com.solvehelp.platform.web.user;

import com.solvehelp.platform.service.EmailVerificationService;
import com.solvehelp.platform.service.VerificationLevelService;
import com.solvehelp.platform.util.EmailDomainValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/users/me/email")
@RequiredArgsConstructor
public class EmailVerificationController {

    private final EmailVerificationService emailVerificationService;
    private final VerificationLevelService verificationLevelService;

    @PostMapping("/request-verify")
    public ResponseEntity<Map<String, Object>> requestVerify(@AuthenticationPrincipal UUID userId,
                                                              @RequestBody Map<String, String> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String email = body.get("email");
        try {
            if (!emailVerificationService.requestVerify(userId, email)) {
                return ResponseEntity.badRequest().body(Map.of(
                        "ok", false,
                        "message", email == null || !EmailDomainValidator.isValidFormat(email)
                                ? "Некорректный email"
                                : "Email-сервис не настроен"));
            }
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "message", e.getMessage()));
        }
        Map<String, Object> resp = new java.util.HashMap<>(Map.of("ok", true, "message", "Код отправлен на email"));
        emailVerificationService.devCode(userId).ifPresent(c -> resp.put("dev_code", c));
        return ResponseEntity.ok(resp);
    }

    @PostMapping("/confirm")
    public ResponseEntity<Map<String, Object>> confirm(@AuthenticationPrincipal UUID userId,
                                                       @RequestBody Map<String, String> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String code = body.get("code");
        if (!emailVerificationService.confirm(userId, code)) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "message", "Неверный или просроченный код"));
        }
        verificationLevelService.refreshIdentifiedLevel(userId);
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
