package com.solvehelp.platform.web.admin;



import com.solvehelp.platform.service.WalletPaymentsService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.ResponseEntity;

import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.security.core.annotation.AuthenticationPrincipal;

import org.springframework.web.bind.annotation.*;



import java.util.List;

import java.util.Map;

import java.util.UUID;



/**

 * Админ-обработка заявок на вывод средств.

 * До подключения выплат ЮKassa перевод выполняется вручную, затем заявка отмечается завершённой.

 */

@RestController

@RequestMapping("/admin/payouts")

@RequiredArgsConstructor

@PreAuthorize("hasAnyRole('OWNER','TECH_COFOUNDER','ADMIN')")

public class AdminPayoutsController {



    private final WalletPaymentsService walletPaymentsService;



    @GetMapping

    public ResponseEntity<List<Map<String, Object>>> pending() {

        return ResponseEntity.ok(walletPaymentsService.listPendingPayoutsForAdmin());

    }



    @PostMapping("/{id}/complete")

    public ResponseEntity<?> complete(@AuthenticationPrincipal UUID adminId, @PathVariable UUID id) {

        if (adminId == null) {

            return ResponseEntity.status(401).build();

        }

        if (!walletPaymentsService.adminCompletePayout(adminId, id)) {

            return ResponseEntity.badRequest().body(Map.of("error", "complete_failed"));

        }

        return ResponseEntity.ok(Map.of("ok", true));

    }



    @PostMapping("/{id}/reject")

    public ResponseEntity<?> reject(@AuthenticationPrincipal UUID adminId,

                                    @PathVariable UUID id,

                                    @RequestBody(required = false) Map<String, Object> body) {

        if (adminId == null) {

            return ResponseEntity.status(401).build();

        }

        String comment = body != null && body.get("comment") != null ? body.get("comment").toString() : null;

        if (!walletPaymentsService.adminRejectPayout(adminId, id, comment)) {

            return ResponseEntity.badRequest().body(Map.of("error", "reject_failed"));

        }

        return ResponseEntity.ok(Map.of("ok", true));

    }

}

