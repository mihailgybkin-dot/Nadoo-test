package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.service.AdminListingsService;
import com.solvehelp.platform.service.ListingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/admin/listings")
@RequiredArgsConstructor
@PreAuthorize("@staffPermissionService.has('LISTINGS_VIEW')")
public class AdminListingsController {

    private final AdminListingsService adminListingsService;
    private final ListingsService listingsService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(name = "listing_type", defaultValue = "rental") String listingType,
            @RequestParam(name = "moderation_status", required = false) String moderationStatus,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(adminListingsService.list(listingType, moderationStatus, page, size));
    }

    @GetMapping("/rental/{id}")
    public ResponseEntity<Map<String, Object>> rentalDetail(@PathVariable UUID id) {
        return adminListingsService.rentalDetail(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/task/{id}")
    public ResponseEntity<Map<String, Object>> taskDetail(@PathVariable UUID id) {
        return adminListingsService.taskDetail(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PreAuthorize("@staffPermissionService.has('LISTINGS_MODERATE')")
    @PostMapping("/rental/{id}/approve")
    public ResponseEntity<?> approveRental(@AuthenticationPrincipal UUID adminId, @PathVariable UUID id) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        return adminListingsService.approveRental(adminId, id)
                ? ResponseEntity.ok(Map.of("ok", true))
                : ResponseEntity.badRequest().body(Map.of("error", "approve_failed"));
    }

    @PreAuthorize("@staffPermissionService.has('LISTINGS_MODERATE')")
    @PostMapping("/rental/{id}/reject")
    public ResponseEntity<?> rejectRental(@AuthenticationPrincipal UUID adminId,
                                          @PathVariable UUID id,
                                          @RequestBody(required = false) Map<String, Object> body) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        String reason = body != null && body.get("reason") != null ? body.get("reason").toString() : "";
        return adminListingsService.rejectRental(adminId, id, reason)
                ? ResponseEntity.ok(Map.of("ok", true))
                : ResponseEntity.badRequest().body(Map.of("error", "reject_failed"));
    }

    @PreAuthorize("@staffPermissionService.has('LISTINGS_MODERATE')")
    @PostMapping("/rental/{id}/hide")
    public ResponseEntity<?> hideRental(@AuthenticationPrincipal UUID adminId,
                                        @PathVariable UUID id,
                                        @RequestBody(required = false) Map<String, Object> body) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        String reason = body != null && body.get("reason") != null ? body.get("reason").toString() : "";
        return adminListingsService.hideRental(adminId, id, reason)
                ? ResponseEntity.ok(Map.of("ok", true))
                : ResponseEntity.badRequest().body(Map.of("error", "hide_failed"));
    }

    @PreAuthorize("@staffPermissionService.has('LISTINGS_MODERATE')")
    @PostMapping("/task/{id}/approve")
    public ResponseEntity<?> approveTask(@AuthenticationPrincipal UUID adminId, @PathVariable UUID id) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        return adminListingsService.approveTask(adminId, id)
                ? ResponseEntity.ok(Map.of("ok", true))
                : ResponseEntity.badRequest().body(Map.of("error", "approve_failed"));
    }

    @PreAuthorize("@staffPermissionService.has('LISTINGS_MODERATE')")
    @PostMapping("/task/{id}/reject")
    public ResponseEntity<?> rejectTask(@AuthenticationPrincipal UUID adminId,
                                        @PathVariable UUID id,
                                        @RequestBody(required = false) Map<String, Object> body) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        String reason = body != null && body.get("reason") != null ? body.get("reason").toString() : "";
        return adminListingsService.rejectTask(adminId, id, reason)
                ? ResponseEntity.ok(Map.of("ok", true))
                : ResponseEntity.badRequest().body(Map.of("error", "reject_failed"));
    }

    @PreAuthorize("@staffPermissionService.has('LISTINGS_MODERATE')")
    @PostMapping("/task/{id}/hide")
    public ResponseEntity<?> hideTask(@AuthenticationPrincipal UUID adminId,
                                      @PathVariable UUID id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        String reason = body != null && body.get("reason") != null ? body.get("reason").toString() : "";
        return adminListingsService.hideTask(adminId, id, reason)
                ? ResponseEntity.ok(Map.of("ok", true))
                : ResponseEntity.badRequest().body(Map.of("error", "hide_failed"));
    }

    /** Пересчитать lat/lon аренд по тексту address (номер дома → 2GIS). */
    @PreAuthorize("@staffPermissionService.has('LISTINGS_MAINTENANCE')")
    @PostMapping("/repair-rental-coords")
    public ResponseEntity<Map<String, Object>> repairRentalCoords() {
        int updated = listingsService.repairRentalCoordinatesFromAddress();
        return ResponseEntity.ok(Map.of("ok", true, "updated", updated));
    }
}
