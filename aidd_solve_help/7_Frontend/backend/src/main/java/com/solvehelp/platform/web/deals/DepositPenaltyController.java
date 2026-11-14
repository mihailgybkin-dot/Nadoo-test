package com.solvehelp.platform.web.deals;

import com.solvehelp.platform.service.DepositPenaltyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/deals")
@RequiredArgsConstructor
public class DepositPenaltyController {

    private final DepositPenaltyService depositPenaltyService;

    @GetMapping("/{id}/deposit-claims")
    public ResponseEntity<?> list(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<Map<String, Object>> list = depositPenaltyService.listForDeal(id, userId);
        return ResponseEntity.ok(Map.of("claims", list));
    }

    @PostMapping("/{id}/deposit-claims/cancel")
    public ResponseEntity<?> cancel(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return depositPenaltyService.cancelUnsettled(id, userId)
                .<ResponseEntity<?>>map(r -> r.containsKey("error")
                        ? ResponseEntity.badRequest().body(r)
                        : ResponseEntity.ok(r))
                .orElse(ResponseEntity.badRequest().build());
    }

    @PostMapping("/{id}/deposit-claims")
    public ResponseEntity<?> open(@AuthenticationPrincipal UUID userId,
                                  @PathVariable UUID id,
                                  @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        return depositPenaltyService.openClaim(id, userId, body != null ? body : Map.of())
                .<ResponseEntity<?>>map(r -> r.containsKey("error")
                        ? ResponseEntity.badRequest().body(r)
                        : ResponseEntity.status(201).body(r))
                .orElse(ResponseEntity.badRequest().build());
    }

    @PostMapping("/deposit-claims/{claimId}/accept")
    public ResponseEntity<?> accept(@AuthenticationPrincipal UUID userId, @PathVariable UUID claimId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return depositPenaltyService.acceptClaim(claimId, userId)
                .<ResponseEntity<?>>map(r -> r.containsKey("error")
                        ? ResponseEntity.badRequest().body(r)
                        : ResponseEntity.ok(r))
                .orElse(ResponseEntity.badRequest().build());
    }

    @PostMapping("/deposit-claims/{claimId}/counter")
    public ResponseEntity<?> counter(@AuthenticationPrincipal UUID userId,
                                     @PathVariable UUID claimId,
                                     @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        return depositPenaltyService.counterOffer(claimId, userId, body != null ? body : Map.of())
                .<ResponseEntity<?>>map(r -> r.containsKey("error")
                        ? ResponseEntity.badRequest().body(r)
                        : ResponseEntity.ok(r))
                .orElse(ResponseEntity.badRequest().build());
    }

    @PostMapping("/deposit-claims/{claimId}/dispute")
    public ResponseEntity<?> dispute(@AuthenticationPrincipal UUID userId,
                                     @PathVariable UUID claimId,
                                     @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String comment = body != null && body.get("comment") != null ? body.get("comment").toString() : null;
        return depositPenaltyService.rejectClaim(claimId, userId, false, comment)
                .<ResponseEntity<?>>map(r -> r.containsKey("error")
                        ? ResponseEntity.badRequest().body(r)
                        : ResponseEntity.ok(r))
                .orElse(ResponseEntity.badRequest().build());
    }
}
