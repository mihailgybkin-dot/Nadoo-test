package com.solvehelp.platform.web.family;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.service.ChildExternalTaskRequestService;
import com.solvehelp.platform.service.FamilyLinkService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.Period;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/family")
@RequiredArgsConstructor
public class FamilyController {

    private final UserRepository userRepository;
    private final FamilyLinkService familyLinkService;
    private final ChildExternalTaskRequestService childExternalTaskRequestService;
    private final com.solvehelp.platform.service.NadoMarketService nadoMarketService;
    private final com.solvehelp.platform.service.CardPaymentsService cardPaymentsService;

    /**
     * Родитель добавляет ребёнка: по детскому ID — сразу привязка;
     * по телефону — приглашение, ребёнок подтверждает в своём кабинете.
     */
    @PostMapping("/children/invite")
    public ResponseEntity<?> inviteChild(@AuthenticationPrincipal UUID parentId,
                                         @RequestBody Map<String, Object> body,
                                         HttpServletRequest request) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        boolean parentalConsents = Boolean.TRUE.equals(body.get("parental_consents_accepted"));
        String ip = request.getRemoteAddr();
        String ua = request.getHeader("User-Agent");
        String childPublicId = body.get("child_public_id") != null ? body.get("child_public_id").toString() : null;
        FamilyLinkService.InviteResult r;
        if (childPublicId != null && !childPublicId.isBlank()) {
            r = familyLinkService.inviteByChildPublicId(parentId, childPublicId, parentalConsents, ip, ua);
        } else {
            String phone = body.get("phone") != null ? body.get("phone").toString() : null;
            r = familyLinkService.inviteByPhone(parentId, phone != null ? phone : "", parentalConsents, ip, ua);
        }
        if (!r.ok()) {
            return ResponseEntity.badRequest().body(Map.of("message", r.message()));
        }
        Map<String, Object> resp = new java.util.HashMap<>();
        resp.put("id", r.inviteId() != null ? r.inviteId().toString() : "");
        resp.put("message", r.message());
        resp.put("linked", r.linked());
        if (r.childId() != null) {
            resp.put("child_id", r.childId().toString());
        }
        return ResponseEntity.ok(resp);
    }

    @DeleteMapping("/children/{childId}")
    public ResponseEntity<?> unlinkChild(@AuthenticationPrincipal UUID parentId,
                                         @PathVariable UUID childId) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        return familyLinkService.unlinkChild(parentId, childId)
                .map(msg -> ResponseEntity.badRequest().<Object>body(Map.of("message", msg)))
                .orElse(ResponseEntity.ok(Map.of("ok", true)));
    }

    @PostMapping("/children/{childId}/card/approve")
    public ResponseEntity<?> approveChildCard(@AuthenticationPrincipal UUID parentId,
                                              @PathVariable UUID childId) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        return familyLinkService.approveChildCard(parentId, childId)
                .map(msg -> ResponseEntity.badRequest().<Object>body(Map.of("message", msg)))
                .orElse(ResponseEntity.ok(Map.of("ok", true)));
    }

    /**
     * Родитель привязывает карту или СБП для вывода заработков ребёнка (семейные задания).
     * Body: payout_type=card|sbp, destination=номер карты или телефон.
     */
    @PostMapping("/children/{childId}/card/bind")
    public ResponseEntity<?> bindChildCard(@AuthenticationPrincipal UUID parentId,
                                           @PathVariable UUID childId,
                                           @RequestBody Map<String, Object> body) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        String type = body != null && body.get("payout_type") != null ? body.get("payout_type").toString() : "";
        String dest = body != null && body.get("destination") != null ? body.get("destination").toString() : "";
        return familyLinkService.bindChildPayout(parentId, childId, type, dest)
                .map(msg -> ResponseEntity.badRequest().<Object>body(Map.of("message", msg)))
                .orElse(ResponseEntity.ok(Map.of("ok", true)));
    }

    /**
     * Привязка карты ребёнка через ЮKassa-карту родителя.
     * Если карты ещё нет — стартует привязку (confirmation_url) с возвратом в семейный кабинет.
     */
    @PostMapping("/children/{childId}/card/bind-yookassa")
    public ResponseEntity<?> bindChildCardYooKassa(@AuthenticationPrincipal UUID parentId,
                                                   @PathVariable UUID childId) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        Optional<String> bound = familyLinkService.bindChildFromParentYooKassaCard(parentId, childId);
        if (bound.isEmpty()) {
            return ResponseEntity.ok(Map.of("ok", true, "bound", true));
        }
        String msg = bound.get();
        if (!msg.contains("Сначала привяжите")) {
            return ResponseEntity.badRequest().body(Map.of("message", msg));
        }
        if (!cardPaymentsService.walletBindAvailable()) {
            return ResponseEntity.status(503).body(Map.of(
                    "error", "payments_unavailable",
                    "message", "Платёжный сервис не подключён."));
        }
        String returnPath = "/app/family?bindChild=" + childId + "&card_bind=done";
        return cardPaymentsService.startBindCard(parentId, returnPath)
                .<ResponseEntity<?>>map(m -> {
                    Map<String, Object> out = new java.util.HashMap<>(m);
                    out.put("ok", true);
                    out.put("bound", false);
                    out.put("needs_yookassa", true);
                    return ResponseEntity.ok(out);
                })
                .orElseGet(() -> {
                    String hint = cardPaymentsService.lastBindError();
                    return ResponseEntity.status(503).body(Map.of(
                            "error", "bind_failed",
                            "message", hint != null && !hint.isBlank()
                                    ? hint
                                    : "Не удалось начать привязку."));
                });
    }

    @PostMapping("/children/{childId}/card/reject")
    public ResponseEntity<?> rejectChildCard(@AuthenticationPrincipal UUID parentId,
                                             @PathVariable UUID childId) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        return familyLinkService.rejectChildCard(parentId, childId)
                .map(msg -> ResponseEntity.badRequest().<Object>body(Map.of("message", msg)))
                .orElse(ResponseEntity.ok(Map.of("ok", true)));
    }

    @GetMapping("/invitations/outgoing")
    public ResponseEntity<List<Map<String, Object>>> outgoing(@AuthenticationPrincipal UUID parentId) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(familyLinkService.listOutgoing(parentId));
    }

    @GetMapping("/invitations/incoming")
    public ResponseEntity<List<Map<String, Object>>> incoming(@AuthenticationPrincipal UUID userId) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(familyLinkService.listIncoming(userId));
    }

    @PostMapping("/invitations/{id}/accept")
    public ResponseEntity<?> acceptInvite(@AuthenticationPrincipal UUID userId,
                                          @PathVariable UUID id) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        return familyLinkService.accept(id, userId)
                .map(msg -> ResponseEntity.badRequest().<Object>body(Map.of("message", msg)))
                .orElse(ResponseEntity.ok(Map.of("ok", true)));
    }

    @PostMapping("/invitations/{id}/reject")
    public ResponseEntity<?> rejectInvite(@AuthenticationPrincipal UUID userId,
                                          @PathVariable UUID id) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        return familyLinkService.reject(id, userId)
                .map(msg -> ResponseEntity.badRequest().<Object>body(Map.of("message", msg)))
                .orElse(ResponseEntity.ok(Map.of("ok", true)));
    }

    @PostMapping("/invitations/{id}/cancel")
    public ResponseEntity<?> cancelInvite(@AuthenticationPrincipal UUID parentId,
                                          @PathVariable UUID id) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        return familyLinkService.cancel(id, parentId)
                .map(msg -> ResponseEntity.badRequest().<Object>body(Map.of("message", msg)))
                .orElse(ResponseEntity.ok(Map.of("ok", true)));
    }

    /** Список детей текущего пользователя (родителя) */
    @GetMapping("/children")
    public ResponseEntity<List<Map<String, Object>>> listChildren(@AuthenticationPrincipal UUID parentId) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        List<User> children = userRepository.findByParentId(parentId);
        List<Map<String, Object>> result = children.stream()
                .map(c -> {
                    Map<String, Object> m = new java.util.HashMap<>();
                    m.put("id", c.getId().toString());
                    m.put("first_name", c.getFirstName() != null ? c.getFirstName() : "");
                    m.put("last_name", c.getLastName() != null ? c.getLastName() : "");
                    m.put("date_of_birth", c.getDateOfBirth() != null ? c.getDateOfBirth().toString() : null);
                    m.put("age", c.getDateOfBirth() != null ? Period.between(c.getDateOfBirth(), LocalDate.now()).getYears() : null);
                    m.put("nadlik_balance", nadoMarketService.nadlikBalanceForCurrentMascot(c));
                    m.put("child_mascot", c.getChildMascot() != null ? c.getChildMascot() : "");
                    m.put("preferred_coin", c.getPreferredCoin() != null ? c.getPreferredCoin() : "nadlik");
                    m.put("child_public_id", c.getChildPublicId() != null ? c.getChildPublicId() : "");
                    m.put("child_card_link_requested", c.isChildCardLinkRequested());
                    m.put("child_card_parent_approved", c.isChildCardParentApproved());
                    m.put("child_payout_bound", c.getChildPayoutDestination() != null && !c.getChildPayoutDestination().isBlank());
                    m.put("child_payout_type", c.getChildPayoutType() != null ? c.getChildPayoutType() : "");
                    m.put("wallet_card_title", c.getWalletCardTitle() != null ? c.getWalletCardTitle() : "");
                    m.put("wallet_card_last4", c.getWalletCardLast4() != null ? c.getWalletCardLast4() : "");
                    m.put("balance_rub", c.getBalanceRub() != null ? c.getBalanceRub().toPlainString() : "0");
                    return m;
                })
                .toList();
        return ResponseEntity.ok(result);
    }

    /** Ребёнок запрашивает у родителя разрешение откликнуться на стороннее задание. */
    @PostMapping("/external-task-requests")
    public ResponseEntity<?> createExternalTaskRequest(@AuthenticationPrincipal UUID userId,
                                                       @RequestBody Map<String, Object> body) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        Object lid = body.get("task_listing_id");
        if (lid == null) {
            return ResponseEntity.badRequest().body(Map.of("message", "Укажите task_listing_id"));
        }
        UUID taskListingId = UUID.fromString(lid.toString());
        return childExternalTaskRequestService.createRequest(userId, taskListingId)
                .map(msg -> ResponseEntity.badRequest().<Object>body(Map.of("message", msg)))
                .orElse(ResponseEntity.status(201).build());
    }

    @GetMapping("/external-task-requests/pending")
    public ResponseEntity<List<Map<String, Object>>> listPendingExternalRequests(@AuthenticationPrincipal UUID parentId) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(childExternalTaskRequestService.listPendingForParent(parentId));
    }

    @PostMapping("/external-task-requests/{id}/approve")
    public ResponseEntity<?> approveExternalRequest(@AuthenticationPrincipal UUID parentId,
                                                    @PathVariable UUID id) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        return childExternalTaskRequestService.approve(parentId, id)
                .map(msg -> ResponseEntity.badRequest().<Object>body(Map.of("message", msg)))
                .orElse(ResponseEntity.ok(Map.of("ok", true)));
    }

    @PostMapping("/external-task-requests/{id}/reject")
    public ResponseEntity<?> rejectExternalRequest(@AuthenticationPrincipal UUID parentId,
                                                   @PathVariable UUID id) {
        if (parentId == null) {
            return ResponseEntity.status(401).build();
        }
        return childExternalTaskRequestService.reject(parentId, id)
                .map(msg -> ResponseEntity.badRequest().<Object>body(Map.of("message", msg)))
                .orElse(ResponseEntity.ok(Map.of("ok", true)));
    }
}
