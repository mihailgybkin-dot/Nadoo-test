package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.service.AdminDealsService;
import com.solvehelp.platform.service.DepositPenaltyService;
import com.solvehelp.platform.service.HandoverActEmailService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/admin/deals")
@RequiredArgsConstructor
@PreAuthorize("@staffPermissionService.has('DEALS_VIEW')")
public class AdminDealsController {

    private final AdminDealsService adminDealsService;
    private final DepositPenaltyService depositPenaltyService;
    private final DealRepository dealRepository;
    private final HandoverActEmailService handoverActEmailService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String deal_type,
            @RequestParam(required = false) String query,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(adminDealsService.list(status, deal_type, query, page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> detail(@PathVariable UUID id) {
        return adminDealsService.detail(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PreAuthorize("@staffPermissionService.has('DEALS_MANAGE')")
    @PostMapping("/{id}/cancel")
    public ResponseEntity<Map<String, Object>> cancel(@AuthenticationPrincipal UUID adminId,
                                                      @PathVariable UUID id,
                                                      @RequestBody Map<String, String> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        String refund = body != null ? body.get("refund") : "full";
        String reason = body != null ? body.get("reason") : "";
        Map<String, Object> r = adminDealsService.adminCancel(adminId, id, refund, reason);
        return Boolean.TRUE.equals(r.get("ok")) ? ResponseEntity.ok(r) : ResponseEntity.badRequest().body(r);
    }

    /**
     * Приоритетная выплата: landlord_period | landlord_delivery | landlord_due |
     * tenant_leftover | tenant_full (весь остаток Кубышки, включая залог).
     */
    @PreAuthorize("@staffPermissionService.has('DEALS_MANAGE')")
    @PostMapping("/{id}/force-payout")
    public ResponseEntity<Map<String, Object>> forcePayout(@AuthenticationPrincipal UUID adminId,
                                                           @PathVariable UUID id,
                                                           @RequestBody Map<String, String> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        String target = body != null ? body.get("target") : null;
        String reason = body != null ? body.get("reason") : "";
        Map<String, Object> r = adminDealsService.forcePayout(adminId, id, target, reason);
        return Boolean.TRUE.equals(r.get("ok")) ? ResponseEntity.ok(r) : ResponseEntity.badRequest().body(r);
    }

    @PreAuthorize("@staffPermissionService.has('DEALS_MANAGE')")
    @PostMapping("/{id}/complete")
    public ResponseEntity<Map<String, Object>> complete(@AuthenticationPrincipal UUID adminId,
                                                        @PathVariable UUID id,
                                                        @RequestBody Map<String, String> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        String reason = body != null ? body.get("reason") : "";
        Map<String, Object> r = adminDealsService.adminComplete(adminId, id, reason);
        return Boolean.TRUE.equals(r.get("ok")) ? ResponseEntity.ok(r) : ResponseEntity.badRequest().body(r);
    }

    /**
     * Решение спора по сделке: refund_initiator (возврат плательщику) |
     * payout_respondent (выплата получателю) | rejected (спор отклонён).
     */
    @PreAuthorize("@staffPermissionService.has('DEALS_MANAGE')")
    @PostMapping("/{id}/resolve-dispute")
    public ResponseEntity<Map<String, Object>> resolveDispute(@AuthenticationPrincipal UUID adminId,
                                                              @PathVariable UUID id,
                                                              @RequestBody Map<String, String> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        String resolution = body != null ? body.get("resolution") : null;
        String comment = body != null ? body.get("comment") : null;
        return adminDealsService.resolveDispute(adminId, id, resolution, comment)
                .map(d -> ResponseEntity.ok(AdminDealMapper.toDetail(d)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "message", "Не удалось решить спор. Проверьте статус сделки (dispute) и resolution: "
                                + "refund_initiator | payout_respondent | rejected.")));
    }

    @GetMapping("/{id}/deposit-claims")
    public ResponseEntity<?> listDepositClaims(@PathVariable UUID id) {
        return ResponseEntity.ok(Map.of("claims", depositPenaltyService.listForAdmin(id)));
    }

    /** Принудительно пересобрать и разослать PDF актов текущим шаблоном. */
    @PreAuthorize("@staffPermissionService.has('DEALS_MANAGE')")
    @PostMapping("/{id}/resend-acts")
    public ResponseEntity<Map<String, Object>> resendActs(@AuthenticationPrincipal UUID adminId,
                                                          @PathVariable UUID id) {
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        Deal deal = dealRepository.findById(id).orElse(null);
        if (deal == null) {
            return ResponseEntity.notFound().build();
        }
        handoverActEmailService.sendHandoverAct(deal);
        if ("completed".equals(deal.getStatus()) || deal.getCompletedAt() != null) {
            handoverActEmailService.sendReturnAct(deal);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ok", true);
        r.put("deal_id", id.toString());
        r.put("handover", true);
        r.put("return_act", "completed".equals(deal.getStatus()) || deal.getCompletedAt() != null);
        return ResponseEntity.ok(r);
    }

    /**
     * Решение претензии по залогу: approved_amount_rub + comment, или reject=true.
     */
    @PreAuthorize("@staffPermissionService.has('DEALS_MANAGE')")
    @PostMapping("/deposit-claims/{claimId}/resolve")
    public ResponseEntity<?> resolveDepositClaim(@AuthenticationPrincipal UUID adminId,
                                                 @PathVariable UUID claimId,
                                                 @RequestBody Map<String, Object> body) {
        if (adminId == null) return ResponseEntity.status(401).build();
        BigDecimal amount = null;
        if (body != null && body.get("approved_amount_rub") != null) {
            amount = new BigDecimal(body.get("approved_amount_rub").toString().replace(',', '.'));
        }
        String comment = body != null && body.get("comment") != null ? body.get("comment").toString() : null;
        boolean reject = body != null && Boolean.TRUE.equals(body.get("reject"));
        if (reject) {
            return depositPenaltyService.rejectClaim(claimId, adminId, true, comment)
                    .<ResponseEntity<?>>map(r -> r.containsKey("error")
                            ? ResponseEntity.badRequest().body(r) : ResponseEntity.ok(r))
                    .orElse(ResponseEntity.badRequest().build());
        }
        return depositPenaltyService.resolveByAdmin(claimId, adminId, amount, comment)
                .<ResponseEntity<?>>map(r -> r.containsKey("error")
                        ? ResponseEntity.badRequest().body(r) : ResponseEntity.ok(r))
                .orElse(ResponseEntity.badRequest().build());
    }
}
