package com.solvehelp.platform.web.verification;

import com.solvehelp.platform.service.VerificationService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/offers")
@RequiredArgsConstructor
public class OffersController {

    private final VerificationService verificationService;

    @GetMapping("/current")
    public ResponseEntity<Map<String, String>> current(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return verificationService.getCurrentOffer()
                .map(ot -> ResponseEntity.ok(Map.of("version", ot.getVersion(), "text", ot.getText())))
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/sign")
    public ResponseEntity<?> sign(@AuthenticationPrincipal UUID userId,
                                  @RequestBody(required = false) Map<String, String> body,
                                  HttpServletRequest request) {
        if (userId == null) return ResponseEntity.status(401).build();
        String version = body != null ? body.get("document_version") : null;
        boolean ok = verificationService.signOffer(userId, version,
                request.getRemoteAddr(), request.getHeader("User-Agent"));
        return ok
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().body(Map.of(
                        "message", "Сначала подтвердите email и примите согласие на обработку ПДн в разделе «Верификация»"));
    }
}
