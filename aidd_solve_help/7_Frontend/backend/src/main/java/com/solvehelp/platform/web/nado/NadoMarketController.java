package com.solvehelp.platform.web.nado;

import com.solvehelp.platform.service.NadoMarketService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/nado-market")
@RequiredArgsConstructor
public class NadoMarketController {

    private final NadoMarketService nadoMarketService;

    @GetMapping("/items")
    public ResponseEntity<List<Map<String, Object>>> items(@AuthenticationPrincipal UUID userId) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(nadoMarketService.catalog(userId));
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(@AuthenticationPrincipal UUID userId) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        nadoMarketService.ensureChildDemoNadliks(userId);
        return ResponseEntity.ok(nadoMarketService.myState(userId));
    }

    @PostMapping("/purchase/{itemId}")
    public ResponseEntity<?> purchase(@AuthenticationPrincipal UUID userId,
                                      @PathVariable UUID itemId) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        Optional<String> err = nadoMarketService.purchase(userId, itemId);
        if (err.isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("message", err.get()));
        }
        return ResponseEntity.ok(Map.<String, Object>of("ok", true));
    }

    @PostMapping("/equip")
    public ResponseEntity<?> equip(@AuthenticationPrincipal UUID userId,
                                   @RequestBody Map<String, Object> body) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        String slot = body.get("slot") != null ? body.get("slot").toString() : null;
        Object raw = body.get("item_id");
        UUID itemId = null;
        if (raw != null && !raw.toString().isBlank()) {
            try {
                itemId = UUID.fromString(raw.toString().trim());
            } catch (IllegalArgumentException e) {
                return ResponseEntity.badRequest().body(Map.of("message", "Некорректный item_id"));
            }
        }
        Optional<String> e = nadoMarketService.equip(userId, slot, itemId);
        if (e.isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("message", e.get()));
        }
        return ResponseEntity.ok(Map.<String, Object>of("ok", true));
    }
}
