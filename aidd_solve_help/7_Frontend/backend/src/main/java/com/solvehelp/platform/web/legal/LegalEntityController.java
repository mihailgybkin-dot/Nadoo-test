package com.solvehelp.platform.web.legal;

import com.solvehelp.platform.service.LegalEntityService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/legal-entity")
@RequiredArgsConstructor
public class LegalEntityController {

    private final LegalEntityService legalEntityService;

    @GetMapping("/profile")
    public ResponseEntity<?> profile(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(legalEntityService.status(userId));
    }

    @PostMapping("/profile")
    public ResponseEntity<?> save(@AuthenticationPrincipal UUID userId,
                                  @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        return legalEntityService.save(userId, body)
                .map(m -> {
                    if (m.containsKey("error")) {
                        return ResponseEntity.badRequest().body(m);
                    }
                    return ResponseEntity.ok(m);
                })
                .orElse(ResponseEntity.status(401).build());
    }
}
