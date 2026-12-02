package com.solvehelp.platform.service.support;

import com.solvehelp.platform.domain.ChatMessage;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealChat;
import com.solvehelp.platform.domain.DepositPenaltyClaim;
import com.solvehelp.platform.domain.SupportIncident;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.ChatMessageRepository;
import com.solvehelp.platform.repository.DealChatRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.DepositPenaltyClaimRepository;
import com.solvehelp.platform.repository.SupportIncidentRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.service.AdminAuditService;
import com.solvehelp.platform.service.AdminDealsService;
import com.solvehelp.platform.service.AdminUsersService;
import com.solvehelp.platform.service.ChatService;
import com.solvehelp.platform.service.DepositPenaltyService;
import com.solvehelp.platform.service.RentalCardPaymentService;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SupportInboxService {

    private static final List<String> ACTIVE_STATUSES =
            List.of(SupportIncident.STATUS_OPEN, SupportIncident.STATUS_IN_PROGRESS);

    private static final Map<String, String> MESSAGE_TEMPLATES = Map.ofEntries(
            Map.entry("greeting", "Здравствуйте! Поддержка Nadoo на связи. Чем можем помочь?"),
            Map.entry("need_info", "Пожалуйста, пришлите дополнительные детали и фото, если есть."),
            Map.entry("need_photos", "Нужны фото повреждений (крупно и общий план). Загрузите их в этот чат."),
            Map.entry("reply_24h", "Ответьте в течение 24 часов в этом чате — иначе решение примем по имеющимся материалам."),
            Map.entry("decision", "Решение поддержки: см. комментарий ниже. Вопросы — только в этом чате."),
            Map.entry("chat_only",
                    "Пишите только в этом чате. Email nadoohelp@mail.ru — только если чат недоступен."),
            Map.entry("looking", "Мы разбираемся по вашему обращению. Ответим в этом чате."),
            Map.entry("resolved", "Обращение закрыто. Если вопрос останется — напишите снова в чат поддержки."),
            Map.entry("refund_done", "Возврат средств выполнен. Проверьте баланс кошелька.")
    );

    private final SupportIncidentRepository incidentRepository;
    private final DealRepository dealRepository;
    private final DealChatRepository dealChatRepository;
    private final DepositPenaltyClaimRepository claimRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final UserRepository userRepository;
    private final RentalListingRepository rentalListingRepository;
    private final TaskListingRepository taskListingRepository;
    private final ChatService chatService;
    private final AdminDealsService adminDealsService;
    private final DepositPenaltyService depositPenaltyService;
    private final AdminUsersService adminUsersService;
    private final AdminAuditService adminAuditService;

    @Value("${platform.inbox.payment-stuck-minutes:45}")
    private int paymentStuckMinutes;

    @Transactional
    public Map<String, Object> listInbox(String status, String type, int page, int size) {
        syncAggregates();
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        String st = status != null ? status.trim() : "";
        String tp = type != null ? type.trim() : "";
        Page<SupportIncident> result;
        if (!st.isEmpty() && !tp.isEmpty()) {
            result = incidentRepository.findByStatusAndIncidentTypeOrderByCreatedAtAsc(st, tp, PageRequest.of(p, s));
        } else if (!st.isEmpty()) {
            result = incidentRepository.findByStatusOrderByCreatedAtAsc(st, PageRequest.of(p, s));
        } else if (!tp.isEmpty()) {
            result = incidentRepository.findByIncidentTypeOrderByCreatedAtAsc(tp, PageRequest.of(p, s));
        } else {
            result = incidentRepository.findAllByOrderByCreatedAtAsc(PageRequest.of(p, s));
        }
        List<Map<String, Object>> items = result.getContent().stream().map(this::incidentSummary).toList();
        Map<String, Object> out = new HashMap<>();
        out.put("items", items);
        out.put("page", p);
        out.put("size", s);
        out.put("total", result.getTotalElements());
        out.put("total_pages", result.getTotalPages());
        return out;
    }

    @Transactional
    public long openCount() {
        syncAggregates();
        return incidentRepository.countByStatusIn(ACTIVE_STATUSES);
    }

    @Transactional
    public Optional<Map<String, Object>> detail(UUID incidentId) {
        SupportIncident inc = incidentRepository.findById(incidentId).orElse(null);
        if (inc == null) {
            return Optional.empty();
        }
        attachChatIfMissing(inc);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("incident", incidentSummary(inc));

        if (inc.getDealId() != null) {
            adminDealsService.detail(inc.getDealId()).ifPresent(d -> out.put("deal", d));
            Deal deal = dealRepository.findById(inc.getDealId()).orElse(null);
            if (deal != null) {
                out.put("parties", partiesOf(deal));
            }
            out.put("deposit_claims", depositPenaltyService.listForAdmin(inc.getDealId()));
        } else if (inc.getDepositClaimId() != null) {
            claimRepository.findById(inc.getDepositClaimId()).ifPresent(c -> {
                out.put("deposit_claims", List.of(claimBrief(c)));
                if (c.getDealId() != null) {
                    adminDealsService.detail(c.getDealId()).ifPresent(d -> out.put("deal", d));
                    dealRepository.findById(c.getDealId()).ifPresent(d -> out.put("parties", partiesOf(d)));
                }
            });
        }

        UUID chatId = inc.getChatId();
        if (chatId != null) {
            List<Map<String, Object>> messages = chatMessageRepository.findByChatIdOrderBySentAtAsc(chatId).stream()
                    .map(this::messageMap)
                    .toList();
            out.put("messages", messages);
            out.put("chat_id", chatId.toString());
            dealChatRepository.findById(chatId).ifPresent(c -> {
                Map<String, Object> chat = new HashMap<>();
                chat.put("id", c.getId().toString());
                chat.put("support_needed", c.isSupportNeeded());
                chat.put("support_requester_id",
                        c.getSupportRequesterId() != null ? c.getSupportRequesterId().toString() : null);
                chat.put("linked_deal_id", c.getLinkedDealId() != null ? c.getLinkedDealId().toString() : null);
                chat.put("chat_kind", ChatService.resolveChatKind(c));
                out.put("chat", chat);
            });
        } else {
            out.put("messages", List.of());
        }

        if (inc.getOpenedByUserId() != null) {
            userRepository.findById(inc.getOpenedByUserId()).ifPresent(u ->
                    out.put("opened_by", Map.of(
                            "id", u.getId().toString(),
                            "display_name", UserDisplayName.from(u),
                            "phone", u.getPhone() != null ? u.getPhone() : "")));
        }
        return Optional.of(out);
    }

    @Transactional
    public Optional<Map<String, Object>> ensureSupportChatAndIncident(UUID userId) {
        DealChat chat = chatService.getOrCreateSupportChat(userId).orElse(null);
        if (chat == null) {
            return Optional.empty();
        }
        SupportIncident incident = incidentRepository
                .findFirstByChatIdAndStatusInOrderByCreatedAtDesc(chat.getId(), ACTIVE_STATUSES)
                .orElseGet(() -> incidentRepository.save(SupportIncident.builder()
                        .incidentType(SupportIncident.TYPE_SUPPORT_THREAD)
                        .status(SupportIncident.STATUS_OPEN)
                        .title("Обращение в поддержку")
                        .chatId(chat.getId())
                        .openedByUserId(userId)
                        .build()));
        Map<String, Object> out = new HashMap<>();
        out.put("chat_id", chat.getId().toString());
        out.put("incident_id", incident.getId().toString());
        out.put("incident", incidentSummary(incident));
        return Optional.of(out);
    }

    @Transactional
    public Optional<SupportIncident> summonFromChat(UUID userId, UUID chatId, UUID dealId) {
        return chatService.summonSupport(userId, chatId, dealId);
    }

    @Transactional
    public Optional<ChatMessage> adminReply(UUID adminId, UUID incidentId, String body) {
        SupportIncident inc = incidentRepository.findById(incidentId).orElse(null);
        if (inc == null) {
            return Optional.empty();
        }
        DealChat chat = attachChatIfMissing(inc);
        if (chat == null) {
            return Optional.empty();
        }
        return chatService.sendSupportMessage(adminId, chat.getId(), body);
    }

    /**
     * Подключает общий чат сделки (арендатор + арендодатель) к обращению,
     * чтобы поддержка писала из админки и стороны видели ответ.
     */
    private DealChat attachChatIfMissing(SupportIncident inc) {
        if (inc == null) {
            return null;
        }
        if (inc.getChatId() != null) {
            DealChat existing = dealChatRepository.findById(inc.getChatId()).orElse(null);
            if (existing != null) {
                existing.setSupportNeeded(true);
                if (existing.getSupportJoinedAt() == null) {
                    existing.setSupportJoinedAt(Instant.now());
                }
                if (inc.getDealId() != null && existing.getLinkedDealId() == null) {
                    existing.setLinkedDealId(inc.getDealId());
                }
                return dealChatRepository.save(existing);
            }
        }
        Deal deal = inc.getDealId() != null ? dealRepository.findById(inc.getDealId()).orElse(null) : null;
        if (deal == null && inc.getDepositClaimId() != null) {
            deal = claimRepository.findById(inc.getDepositClaimId())
                    .flatMap(c -> dealRepository.findById(c.getDealId()))
                    .orElse(null);
            if (deal != null && inc.getDealId() == null) {
                inc.setDealId(deal.getId());
            }
        }
        DealChat chat = chatService.ensureDealPartyChat(deal).orElse(null);
        if (chat == null && inc.getOpenedByUserId() != null) {
            chat = chatService.getOrCreateSupportChat(inc.getOpenedByUserId()).orElse(null);
        }
        if (chat != null) {
            inc.setChatId(chat.getId());
            incidentRepository.save(inc);
        }
        return chat;
    }

    @Transactional
    public Optional<Map<String, Object>> adminPlaybook(UUID adminId, UUID incidentId,
                                                       String action, Map<String, Object> params) {
        if (adminId == null || incidentId == null || action == null || action.isBlank()) {
            return Optional.empty();
        }
        SupportIncident inc = incidentRepository.findById(incidentId).orElse(null);
        if (inc == null) {
            return Optional.empty();
        }
        attachChatIfMissing(inc);
        String act = action.trim().toLowerCase();
        if ("deposit_resolve_amount".equals(act)) {
            act = "deposit_resolve";
        }
        Map<String, Object> p = params != null ? params : Map.of();
        String comment = str(p.get("comment"));
        if (comment.isBlank()) {
            comment = str(p.get("reason"));
        }

        boolean financial = List.of(
                "dispute_refund_tenant", "dispute_payout_landlord", "dispute_reject",
                "deposit_resolve", "deposit_full_return",
                "cancel_deal_full", "cancel_deal_deposit_only", "cancel_deal_none",
                "pause_payouts_both", "suspend_user",
                "force_payout_landlord", "force_refund_tenant"
        ).contains(act);
        if (financial && comment.isBlank()) {
            return Optional.of(Map.of("ok", false, "error", "comment_required",
                    "message", "Для финансовых действий укажите comment/reason."));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("action", act);
        boolean ok = false;
        String summary = null;

        switch (act) {
            case "dispute_refund_tenant" -> {
                if (inc.getDealId() == null) break;
                ok = adminDealsService.resolveDispute(adminId, inc.getDealId(), "refund_initiator", comment).isPresent();
                summary = "Спор: возврат арендатору/заказчику";
                if (ok) markResolved(inc, adminId, comment);
            }
            case "dispute_payout_landlord" -> {
                if (inc.getDealId() == null) break;
                ok = adminDealsService.resolveDispute(adminId, inc.getDealId(), "payout_respondent", comment).isPresent();
                summary = "Спор: выплата арендодателю/исполнителю";
                if (ok) markResolved(inc, adminId, comment);
            }
            case "force_payout_landlord" -> {
                if (inc.getDealId() == null) break;
                Map<String, Object> r = adminDealsService.forcePayout(
                        adminId, inc.getDealId(), "landlord_due", comment);
                ok = Boolean.TRUE.equals(r.get("ok"));
                summary = ok ? "Приоритетная выплата арендодателю" : "Приоритетная выплата не прошла";
                result.putAll(r);
            }
            case "force_refund_tenant" -> {
                if (inc.getDealId() == null) break;
                Map<String, Object> r = adminDealsService.forcePayout(
                        adminId, inc.getDealId(), "tenant_leftover", comment);
                ok = Boolean.TRUE.equals(r.get("ok"));
                summary = ok ? "Возврат остатка аренды арендатору" : "Возврат остатка не прошёл";
                result.putAll(r);
            }
            case "dispute_reject" -> {
                if (inc.getDealId() == null) break;
                ok = adminDealsService.resolveDispute(adminId, inc.getDealId(), "rejected", comment).isPresent();
                summary = "Спор отклонён";
                if (ok) markResolved(inc, adminId, comment);
            }
            case "deposit_resolve" -> {
                UUID claimId = resolveClaimId(inc, p);
                if (claimId == null) break;
                BigDecimal amount = parseAmount(p.get("amount"));
                if (amount == null) amount = parseAmount(p.get("approved_amount_rub"));
                Optional<Map<String, Object>> r =
                        depositPenaltyService.resolveByAdmin(claimId, adminId, amount, comment);
                ok = r.isPresent() && !r.get().containsKey("error");
                summary = "Претензия по залогу решена";
                if (ok) markResolved(inc, adminId, comment);
                r.ifPresent(result::putAll);
            }
            case "deposit_full_return" -> {
                UUID claimId = resolveClaimId(inc, p);
                if (claimId == null) break;
                Optional<Map<String, Object>> r =
                        depositPenaltyService.resolveByAdmin(claimId, adminId, BigDecimal.ZERO, comment);
                ok = r.isPresent() && !r.get().containsKey("error");
                summary = "Полный возврат залога (approved=0)";
                if (ok) markResolved(inc, adminId, comment);
                r.ifPresent(result::putAll);
            }
            case "cancel_deal_full" -> {
                if (inc.getDealId() == null) break;
                Map<String, Object> cancel = adminDealsService.adminCancel(adminId, inc.getDealId(), "full", comment);
                ok = Boolean.TRUE.equals(cancel.get("ok"));
                summary = "Сделка отменена с полным возвратом";
                result.putAll(cancel);
                if (ok) markResolved(inc, adminId, comment);
            }
            case "cancel_deal_deposit_only" -> {
                if (inc.getDealId() == null) break;
                Map<String, Object> cancel = adminDealsService.adminCancel(adminId, inc.getDealId(), "deposit_only", comment);
                ok = Boolean.TRUE.equals(cancel.get("ok"));
                summary = "Сделка отменена, возврат только залога";
                result.putAll(cancel);
                if (ok) markResolved(inc, adminId, comment);
            }
            case "cancel_deal_none" -> {
                if (inc.getDealId() == null) break;
                Map<String, Object> cancel = adminDealsService.adminCancel(adminId, inc.getDealId(), "none", comment);
                ok = Boolean.TRUE.equals(cancel.get("ok"));
                summary = "Сделка отменена без возврата";
                result.putAll(cancel);
                if (ok) markResolved(inc, adminId, comment);
            }
            case "pause_payouts_both" -> {
                Deal d = inc.getDealId() != null ? dealRepository.findById(inc.getDealId()).orElse(null) : null;
                if (d == null) break;
                int n = 0;
                for (UUID uid : partyIds(d)) {
                    if (setPayoutPaused(uid, true, comment)) n++;
                }
                ok = n > 0;
                summary = "Выплаты сторон приостановлены (" + n + ")";
                adminAuditService.log(adminId, "inbox_pause_payouts", inc.getDealId(), null, null, comment, null);
            }
            case "resume_payouts" -> {
                Deal d = inc.getDealId() != null ? dealRepository.findById(inc.getDealId()).orElse(null) : null;
                if (d == null) break;
                int n = 0;
                for (UUID uid : partyIds(d)) {
                    if (setPayoutPaused(uid, false, null)) n++;
                }
                ok = n > 0;
                summary = "Выплаты сторон возобновлены (" + n + ")";
                adminAuditService.log(adminId, "inbox_resume_payouts", inc.getDealId(), null, null, comment, null);
            }
            case "suspend_user" -> {
                UUID target = parseUuid(p.get("user_id"));
                if (target == null && inc.getOpenedByUserId() != null) {
                    target = inc.getOpenedByUserId();
                }
                if (target == null) break;
                ok = adminUsersService.suspend(adminId, target, comment);
                summary = "Пользователь заблокирован";
            }
            case "message_template" -> {
                String key = str(p.get("template_key"));
                String text = MESSAGE_TEMPLATES.getOrDefault(key, str(p.get("body")));
                if (text.isBlank()) {
                    text = MESSAGE_TEMPLATES.get("greeting");
                }
                if (inc.getChatId() == null) break;
                Optional<ChatMessage> msg = chatService.sendSupportMessage(adminId, inc.getChatId(), text);
                ok = msg.isPresent();
                summary = "Шаблонное сообщение: " + (key.isBlank() ? "custom" : key);
                msg.ifPresent(m -> result.put("message_id", m.getId().toString()));
            }
            case "resolve", "close" -> {
                if (SupportIncident.STATUS_RESOLVED.equals(inc.getStatus())) {
                    ok = true;
                    summary = "Обращение уже закрыто";
                    break;
                }
                String note = comment.isBlank() ? "Закрыто админом" : comment;
                markResolved(inc, adminId, note);
                if (inc.getChatId() != null) {
                    chatService.sendSupportMessage(adminId, inc.getChatId(),
                            MESSAGE_TEMPLATES.get("resolved"));
                    dealChatRepository.findById(inc.getChatId()).ifPresent(c -> {
                        if (c.isSupportNeeded()) {
                            c.setSupportNeeded(false);
                            dealChatRepository.save(c);
                        }
                    });
                }
                ok = true;
                summary = "Обращение закрыто";
            }
            default -> {
                return Optional.of(Map.of("ok", false, "error", "unknown_action",
                        "message", "Неизвестное действие: " + act));
            }
        }

        result.put("ok", ok);
        if (summary != null) {
            result.put("summary", summary);
            if (ok && inc.getChatId() != null) {
                chatService.sendSystemMessage(inc.getChatId(), adminId,
                        "Поддержка: " + summary + (comment.isBlank() ? "" : " — " + comment));
            }
            if (ok && !List.of("message_template", "pause_payouts_both", "resume_payouts", "suspend_user")
                    .contains(act)) {
                adminAuditService.log(adminId, "inbox_" + act, inc.getDealId(),
                        inc.getOpenedByUserId(), parseAmount(p.get("amount")), comment, null);
            }
        }
        if (!ok && !result.containsKey("error")) {
            result.put("error", "action_failed");
            result.put("message", "Не удалось выполнить действие. Проверьте статус сделки/претензии.");
        }
        return Optional.of(result);
    }

    @Transactional
    public void syncAggregates() {
        Instant now = Instant.now();

        for (Deal d : dealRepository.findByStatus("dispute")) {
            upsertDealDispute(d, now);
        }

        Instant cutoff = now.minus(Math.max(paymentStuckMinutes, 1), ChronoUnit.MINUTES);
        for (Deal d : dealRepository.findCardHoldPaymentStuck(RentalCardPaymentService.RAIL_CARD_HOLD, cutoff)) {
            upsertPaymentStuck(d, now);
        }
    }

    private void upsertDealDispute(Deal d, Instant now) {
        Optional<SupportIncident> existing = incidentRepository
                .findFirstByDealIdAndIncidentTypeAndStatusInOrderByCreatedAtDesc(
                        d.getId(), SupportIncident.TYPE_DEAL_DISPUTE, ACTIVE_STATUSES);
        if (existing.isPresent()) {
            return;
        }
        String title = "Спор по сделке " + shortDealTitle(d);
        incidentRepository.save(SupportIncident.builder()
                .incidentType(SupportIncident.TYPE_DEAL_DISPUTE)
                .status(SupportIncident.STATUS_OPEN)
                .title(title)
                .dealId(d.getId())
                .chatId(d.getChatId())
                .openedByUserId(d.getDisputeOpenedBy())
                .amountRub(d.getTotalAmountRub())
                .createdAt(d.getDisputeOpenedAt() != null ? d.getDisputeOpenedAt() : now)
                .updatedAt(now)
                .build());
    }

    private void upsertPaymentStuck(Deal d, Instant now) {
        Optional<SupportIncident> existing = incidentRepository
                .findFirstByDealIdAndIncidentTypeAndStatusInOrderByCreatedAtDesc(
                        d.getId(), SupportIncident.TYPE_PAYMENT_STUCK, ACTIVE_STATUSES);
        if (existing.isPresent()) {
            return;
        }
        incidentRepository.save(SupportIncident.builder()
                .incidentType(SupportIncident.TYPE_PAYMENT_STUCK)
                .status(SupportIncident.STATUS_OPEN)
                .title("Зависшая оплата card_hold")
                .dealId(d.getId())
                .chatId(d.getChatId())
                .openedByUserId(d.getTenantId())
                .amountRub(d.getTotalAmountRub())
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private void markResolved(SupportIncident inc, UUID adminId, String note) {
        inc.setStatus(SupportIncident.STATUS_RESOLVED);
        inc.setResolvedAt(Instant.now());
        inc.setAssigneeAdminId(adminId);
        if (note != null && !note.isBlank()) {
            inc.setResolutionNote(note);
        }
        incidentRepository.save(inc);
    }

    private boolean setPayoutPaused(UUID userId, boolean paused, String reason) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) return false;
        u.setPayoutPaused(paused);
        u.setPayoutPausedUntil(null);
        u.setPayoutPauseReason(paused ? reason : null);
        userRepository.save(u);
        return true;
    }

    private UUID resolveClaimId(SupportIncident inc, Map<String, Object> p) {
        UUID fromParam = parseUuid(p.get("deposit_claim_id"));
        if (fromParam != null) return fromParam;
        if (inc.getDepositClaimId() != null) return inc.getDepositClaimId();
        if (inc.getDealId() != null) {
            return claimRepository
                    .findFirstByDealIdAndStatusInOrderByCreatedAtDesc(inc.getDealId(), DepositPenaltyService.OPEN_STATUSES)
                    .map(DepositPenaltyClaim::getId)
                    .orElse(null);
        }
        return null;
    }

    private Map<String, Object> incidentSummary(SupportIncident i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.getId().toString());
        m.put("incident_type", i.getIncidentType());
        m.put("type", i.getIncidentType());
        m.put("status", i.getStatus());
        m.put("title", i.getTitle());
        m.put("chat_id", i.getChatId() != null ? i.getChatId().toString() : null);
        m.put("deal_id", i.getDealId() != null ? i.getDealId().toString() : null);
        m.put("deposit_claim_id", i.getDepositClaimId() != null ? i.getDepositClaimId().toString() : null);
        m.put("opened_by_user_id", i.getOpenedByUserId() != null ? i.getOpenedByUserId().toString() : null);
        m.put("assignee_admin_id", i.getAssigneeAdminId() != null ? i.getAssigneeAdminId().toString() : null);
        m.put("amount_rub", i.getAmountRub() != null ? i.getAmountRub().toPlainString() : null);
        m.put("created_at", i.getCreatedAt() != null ? i.getCreatedAt().toString() : null);
        m.put("updated_at", i.getUpdatedAt() != null ? i.getUpdatedAt().toString() : null);
        m.put("resolved_at", i.getResolvedAt() != null ? i.getResolvedAt().toString() : null);
        m.put("resolution_note", i.getResolutionNote());
        m.put("sla_color", slaColor(i.getCreatedAt()));
        Deal deal = i.getDealId() != null ? dealRepository.findById(i.getDealId()).orElse(null) : null;
        DepositPenaltyClaim claim = i.getDepositClaimId() != null
                ? claimRepository.findById(i.getDepositClaimId()).orElse(null)
                : null;
        if (claim == null && deal != null) {
            claim = claimRepository.findByDealIdOrderByCreatedAtDesc(deal.getId()).stream().findFirst().orElse(null);
        }
        fillPlainLanguage(m, i, deal, claim);
        if (deal != null) {
            List<String> names = new ArrayList<>();
            for (Map<String, Object> party : partiesOf(deal)) {
                Object n = party.get("display_name");
                if (n != null && !n.toString().isBlank()) names.add(n.toString());
            }
            m.put("party_names", names);
            m.put("parties_brief", String.join(" · ", names));
        }
        return m;
    }

    private void fillPlainLanguage(Map<String, Object> m, SupportIncident i, Deal deal, DepositPenaltyClaim claim) {
        String listing = listingTitleOf(deal);
        String tenant = deal != null ? userName(deal.getTenantId()) : "";
        String landlord = deal != null ? userName(deal.getLandlordId()) : "";
        String customer = deal != null ? userName(deal.getCustomerId()) : "";
        String executor = deal != null ? userName(deal.getExecutorId()) : "";
        String dealStatus = deal != null ? dealStatusRu(deal.getStatus()) : "";
        m.put("listing_title", listing.isBlank() ? null : listing);
        m.put("deal_status_label", dealStatus.isBlank() ? null : dealStatus);
        m.put("tenant_name", tenant.isBlank() ? null : tenant);
        m.put("landlord_name", landlord.isBlank() ? null : landlord);

        BigDecimal deposit = deal != null ? nz(deal.getEscrowDepositRub()) : BigDecimal.ZERO;
        BigDecimal keep = claim != null ? nz(claim.getClaimedAmountRub()) : BigDecimal.ZERO;
        if (claim != null && claim.getApprovedAmountRub() != null) {
            keep = nz(claim.getApprovedAmountRub());
        }
        BigDecimal refund = deposit.subtract(keep).max(BigDecimal.ZERO);
        if (claim != null) {
            m.put("keep_rub", keep.toPlainString());
            m.put("refund_rub", refund.toPlainString());
            m.put("deposit_rub", deposit.toPlainString());
        }

        String type = i.getIncidentType() != null ? i.getIncidentType() : "";
        String headline;
        String story;
        if (claim != null && (SupportIncident.TYPE_DEPOSIT_CLAIM.equals(type)
                || "disputed".equals(claim.getStatus()))) {
            headline = "Спор по залогу"
                    + (listing.isBlank() ? "" : " «" + listing + "»")
                    + ": арендодатель хочет удержать " + keep.toPlainString() + " ₽ из " + deposit.toPlainString() + " ₽";
            StringBuilder sb = new StringBuilder();
            if (!landlord.isBlank()) {
                sb.append("Арендодатель ").append(landlord)
                        .append(" хочет оставить себе ").append(keep.toPlainString()).append(" ₽ из залога.");
            } else {
                sb.append("Арендодатель хочет удержать ").append(keep.toPlainString()).append(" ₽ из залога.");
            }
            sb.append(" Арендатору").append(tenant.isBlank() ? "" : " (" + tenant + ")")
                    .append(" тогда вернётся ").append(refund.toPlainString()).append(" ₽.");
            if (!dealStatus.isBlank()) {
                sb.append(" Сделка сейчас: ").append(dealStatus).append(".");
            }
            if (claim.getEvidenceUrls() != null && !claim.getEvidenceUrls().isEmpty()) {
                sb.append(" Фото от арендодателя: ").append(claim.getEvidenceUrls().size()).append(" шт.");
            } else {
                sb.append(" Фото повреждений не приложены.");
            }
            if (claim.getReason() != null && !claim.getReason().isBlank()) {
                sb.append(" Комментарий: ").append(claim.getReason().trim());
            }
            if ("disputed".equals(claim.getStatus())) {
                sb.append(" Арендатор не согласился и попросил поддержку.");
            } else if ("open".equals(claim.getStatus())) {
                sb.append(" Арендатор ещё не ответил.");
            }
            story = sb.toString();
        } else if (SupportIncident.TYPE_PAYMENT_STUCK.equals(type)) {
            headline = "Не прошла оплата"
                    + (listing.isBlank() ? "" : " «" + listing + "»");
            story = "Оплата по сделке зависла."
                    + (deal != null && deal.getTotalAmountRub() != null
                    ? " Сумма " + deal.getTotalAmountRub().toPlainString() + " ₽." : "")
                    + (tenant.isBlank() ? "" : " Арендатор: " + tenant + ".")
                    + (dealStatus.isBlank() ? "" : " Статус: " + dealStatus + ".");
        } else if (SupportIncident.TYPE_DEAL_DISPUTE.equals(type)) {
            boolean rental = deal != null && "rental".equals(deal.getDealType());
            headline = (rental ? "Спор по аренде" : "Спор по заданию")
                    + (listing.isBlank() ? "" : " «" + listing + "»");
            StringBuilder sb = new StringBuilder();
            sb.append("Кто-то из сторон позвал поддержку.");
            if (rental) {
                if (!landlord.isBlank()) sb.append(" Арендодатель: ").append(landlord).append(".");
                if (!tenant.isBlank()) sb.append(" Арендатор: ").append(tenant).append(".");
                if (deposit.compareTo(BigDecimal.ZERO) > 0) {
                    sb.append(" Залог ").append(deposit.toPlainString()).append(" ₽.");
                }
            } else {
                if (!customer.isBlank()) sb.append(" Заказчик: ").append(customer).append(".");
                if (!executor.isBlank()) sb.append(" Исполнитель: ").append(executor).append(".");
            }
            if (!dealStatus.isBlank()) sb.append(" Сделка сейчас: ").append(dealStatus).append(".");
            if (deal != null && deal.getTotalAmountRub() != null) {
                sb.append(" Сумма сделки ").append(deal.getTotalAmountRub().toPlainString()).append(" ₽.");
            }
            story = sb.toString();
        } else {
            headline = i.getTitle() != null && !i.getTitle().isBlank() ? i.getTitle() : "Обращение в поддержку";
            story = listing.isBlank()
                    ? "Пользователь написал в поддержку."
                    : "Обращение по объявлению «" + listing + "».";
        }
        m.put("headline", headline);
        m.put("story", story);
    }

    private String listingTitleOf(Deal deal) {
        if (deal == null) return "";
        if (deal.getRentalListingId() != null) {
            return rentalListingRepository.findById(deal.getRentalListingId())
                    .map(RentalListing::getTitle).orElse("");
        }
        if (deal.getTaskListingId() != null) {
            return taskListingRepository.findById(deal.getTaskListingId())
                    .map(t -> firstLine(t.getDescription())).orElse("");
        }
        return "";
    }

    private String userName(UUID userId) {
        if (userId == null) return "";
        return userRepository.findById(userId).map(UserDisplayName::from).orElse("");
    }

    private static String dealStatusRu(String status) {
        if (status == null) return "";
        return switch (status) {
            case "draft", "pending_escrow" -> "ожидает оплаты";
            case "pending_payment" -> "ожидает оплаты исполнителю";
            case "pending_confirmation" -> "ожидает подтверждения";
            case "active" -> "идёт";
            case "return_requested" -> "ожидает приёмки возврата";
            case "completed" -> "завершена";
            case "cancelled" -> "отменена";
            case "dispute" -> "спор, средства заморожены";
            default -> status;
        };
    }

    private static String firstLine(String text) {
        if (text == null || text.isBlank()) return "";
        String t = text.trim();
        int nl = t.indexOf('\n');
        String line = nl < 0 ? t : t.substring(0, nl).trim();
        return line.length() > 80 ? line.substring(0, 80) + "…" : line;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    private static String slaColor(Instant createdAt) {
        if (createdAt == null) return "green";
        long hours = java.time.Duration.between(createdAt, Instant.now()).toHours();
        if (hours >= 24) return "red";
        if (hours >= 2) return "amber";
        return "green";
    }

    private Map<String, Object> messageMap(ChatMessage m) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", m.getId().toString());
        map.put("chat_id", m.getChatId().toString());
        map.put("sender_id", m.getSenderId().toString());
        map.put("sender_role", m.getSenderRole() != null ? m.getSenderRole() : ChatService.ROLE_USER);
        map.put("body", m.getBody());
        map.put("sent_at", m.getSentAt().toString());
        if (ChatService.ROLE_SUPPORT.equals(m.getSenderRole())) {
            map.put("display_as", "Поддержка Nadoo");
        }
        return map;
    }

    private Map<String, Object> claimBrief(DepositPenaltyClaim c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId().toString());
        m.put("deal_id", c.getDealId().toString());
        m.put("status", c.getStatus());
        m.put("claimed_amount_rub", c.getClaimedAmountRub() != null ? c.getClaimedAmountRub().toPlainString() : null);
        m.put("reason", c.getReason());
        return m;
    }

    private List<Map<String, Object>> partiesOf(Deal d) {
        List<Map<String, Object>> parties = new ArrayList<>();
        addParty(parties, "tenant", d.getTenantId());
        addParty(parties, "landlord", d.getLandlordId());
        addParty(parties, "customer", d.getCustomerId());
        addParty(parties, "executor", d.getExecutorId());
        return parties;
    }

    private void addParty(List<Map<String, Object>> parties, String role, UUID userId) {
        if (userId == null) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("user_id", userId.toString());
        userRepository.findById(userId).ifPresent(u -> {
            m.put("display_name", UserDisplayName.from(u));
            m.put("payout_paused", u.isPayoutCurrentlyPaused());
            m.put("account_status", u.getAccountStatus());
        });
        parties.add(m);
    }

    private static List<UUID> partyIds(Deal d) {
        List<UUID> ids = new ArrayList<>();
        if (d.getTenantId() != null) ids.add(d.getTenantId());
        if (d.getLandlordId() != null) ids.add(d.getLandlordId());
        if (d.getCustomerId() != null) ids.add(d.getCustomerId());
        if (d.getExecutorId() != null) ids.add(d.getExecutorId());
        return ids;
    }

    private static String shortDealTitle(Deal d) {
        String type = d.getDealType() != null ? d.getDealType() : "deal";
        return type + " · " + d.getId().toString().substring(0, 8);
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    private static UUID parseUuid(Object o) {
        if (o == null) return null;
        try {
            return UUID.fromString(o.toString().trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal parseAmount(Object o) {
        if (o == null) return null;
        try {
            return new BigDecimal(o.toString().trim().replace(',', '.'));
        } catch (Exception e) {
            return null;
        }
    }
}
