package com.solvehelp.platform.web.wallet;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.service.BeneficiaryService;
import com.solvehelp.platform.service.ChildProfilePolicy;
import com.solvehelp.platform.service.VerificationLevelService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/wallet/beneficiary")
@RequiredArgsConstructor
public class BeneficiaryController {

    private final BeneficiaryService beneficiaryService;
    private final VerificationLevelService verificationLevelService;
    private final UserRepository userRepository;

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status(@AuthenticationPrincipal UUID userId) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        beneficiaryService.refreshActivationStatus(userId);
        return ResponseEntity.ok(beneficiaryService.status(userId));
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@AuthenticationPrincipal UUID userId,
                                      @RequestBody Map<String, Object> body) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        User user = userRepository.findById(userId).orElse(null);
        if (user != null && ChildProfilePolicy.isChildAccount(user)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "child_forbidden",
                    "message", "Ребёнок не указывает реквизиты самостоятельно. Карту привязывает родитель в семейном кабинете."));
        }
        return beneficiaryService.register(userId, body != null ? body : Map.of())
                .<ResponseEntity<?>>map(r -> {
                    if (r.containsKey("error")) {
                        return ResponseEntity.badRequest().body(r);
                    }
                    verificationLevelService.refreshIdentifiedLevel(userId);
                    return ResponseEntity.ok(r);
                })
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "register_failed",
                        "message", "Не удалось зарегистрировать выплаты.")));
    }
}
