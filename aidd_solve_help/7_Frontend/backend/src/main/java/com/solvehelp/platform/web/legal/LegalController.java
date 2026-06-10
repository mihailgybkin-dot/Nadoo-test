package com.solvehelp.platform.web.legal;

import com.solvehelp.platform.service.ConsentService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class LegalController {

    private final ConsentService consentService;

    @GetMapping("/legal/documents")
    public ResponseEntity<List<Map<String, String>>> documents() {
        return ResponseEntity.ok(consentService.listDocuments());
    }

    @PostMapping("/consents/accept")
    public ResponseEntity<Map<String, Object>> accept(@AuthenticationPrincipal UUID userId,
                                                        @RequestBody Map<String, String> body,
                                                        HttpServletRequest request) {
        if (userId == null) return ResponseEntity.status(401).build();
        String type = body.get("document_type");
        String version = body.get("version");
        boolean ok = consentService.accept(userId, type, version,
                request.getRemoteAddr(), request.getHeader("User-Agent"));
        if (!ok) return ResponseEntity.badRequest().body(Map.of("ok", false));
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
