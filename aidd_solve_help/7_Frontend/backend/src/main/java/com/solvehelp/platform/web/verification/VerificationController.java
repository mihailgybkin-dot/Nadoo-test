package com.solvehelp.platform.web.verification;

import com.solvehelp.platform.service.VerificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/verification")
@RequiredArgsConstructor
public class VerificationController {

    private final VerificationService verificationService;

    @PostMapping("/submit")
    public ResponseEntity<Map<String, Object>> submit(@AuthenticationPrincipal UUID userId,
                                                      @RequestParam(value = "documents", required = false) MultipartFile[] documents,
                                                      @RequestParam(value = "document", required = false) MultipartFile file) {
        if (userId == null) return ResponseEntity.status(401).build();
        java.util.ArrayList<MultipartFile> files = new java.util.ArrayList<>();
        if (documents != null) {
            for (MultipartFile f : documents) {
                if (f != null && !f.isEmpty()) {
                    files.add(f);
                }
            }
        }
        if (files.isEmpty() && file != null && !file.isEmpty()) {
            files.add(file);
        }
        VerificationService.SubmitDocumentResult r = verificationService.submitDocuments(userId, files);
        if (r.ok()) {
            return ResponseEntity.ok(Map.of("ok", true, "message", r.message()));
        }
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("ok", false);
        body.put("message", r.message());
        if (r.error() != null) {
            body.put("error", r.error());
        }
        return ResponseEntity.badRequest().body(body);
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(verificationService.verificationProgress(userId));
    }
}
