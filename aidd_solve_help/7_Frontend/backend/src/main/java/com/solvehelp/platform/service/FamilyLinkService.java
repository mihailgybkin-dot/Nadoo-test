package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.ParentLinkInvite;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.ParentLinkInviteRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.util.PhoneUtil;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FamilyLinkService {

    private final UserRepository userRepository;
    private final ParentLinkInviteRepository inviteRepository;
    private final ConsentService consentService;
    private final CardPaymentsService cardPaymentsService;

    public Optional<User> findUserByPhoneInput(String rawPhone) {
        Optional<String> normalized = PhoneUtil.normalizeForLookup(rawPhone);
        if (normalized.isEmpty()) {
            return Optional.empty();
        }
        String n = normalized.get();
        if (!PhoneUtil.matchesAuthPattern(n)) {
            return Optional.empty();
        }
        Optional<User> a = userRepository.findByPhone(n);
        if (a.isPresent()) {
            return a;
        }
        if (n.startsWith("+")) {
            return userRepository.findByPhone(n.substring(1));
        }
        return Optional.empty();
    }

    @Transactional
    public InviteResult inviteByChildPublicId(UUID parentId, String rawId, boolean parentalConsentsAccepted,
                                              String ip, String userAgent) {
        if (parentId == null) {
            return InviteResult.error("Не авторизован");
        }
        String code = normalizeChildPublicId(rawId);
        if (code.isBlank()) {
            return InviteResult.error("Введите детский ID (например ND-ABC123)");
        }
        Optional<User> childOpt = userRepository.findByChildPublicId(code);
        if (childOpt.isEmpty() && !code.contains("-") && code.startsWith("ND") && code.length() > 2) {
            // NDABC123 → ND-ABC123
            String withHyphen = "ND-" + code.substring(2);
            childOpt = userRepository.findByChildPublicId(withHyphen);
            code = withHyphen;
        }
        if (childOpt.isEmpty()) {
            return InviteResult.error("Аккаунт с таким детским ID не найден");
        }
        // ID с экрана ребёнка — достаточное подтверждение: привязываем сразу (без ожидания accept).
        return linkChildDirectly(parentId, childOpt.get(), parentalConsentsAccepted, ip, userAgent);
    }

    @Transactional
    public InviteResult inviteByPhone(UUID parentId, String rawPhone, boolean parentalConsentsAccepted,
                                      String ip, String userAgent) {
        if (parentId == null) {
            return InviteResult.error("Не авторизован");
        }
        Optional<String> normalized = PhoneUtil.normalizeForLookup(rawPhone);
        if (normalized.isEmpty() || !PhoneUtil.matchesAuthPattern(normalized.get())) {
            return InviteResult.error("Введите корректный номер телефона");
        }
        Optional<User> childOpt = findUserByPhoneInput(rawPhone);
        if (childOpt.isEmpty()) {
            return InviteResult.error("Пользователь с таким номером не найден. Ребёнок должен зарегистрироваться в приложении.");
        }
        return inviteExistingChild(parentId, childOpt.get(), parentalConsentsAccepted, ip, userAgent);
    }

    /**
     * Привязка по детскому ID: сразу выставляет parent_id (код ND-… есть только у ребёнка).
     */
    private InviteResult linkChildDirectly(UUID parentId, User child, boolean parentalConsentsAccepted,
                                           String ip, String userAgent) {
        InviteResult gate = validateChildForLink(parentId, child, parentalConsentsAccepted);
        if (gate != null) {
            return gate;
        }
        consentService.acceptParentalConsentsForChild(child.getId(), ip, userAgent);
        // Закрываем все pending-приглашения по этому ребёнку.
        for (ParentLinkInvite pending : inviteRepository.findByChildIdAndStatusOrderByCreatedAtDesc(
                child.getId(), ParentLinkInvite.STATUS_PENDING)) {
            pending.setStatus(pending.getParentId().equals(parentId)
                    ? ParentLinkInvite.STATUS_ACCEPTED
                    : ParentLinkInvite.STATUS_CANCELLED);
            pending.setResolvedAt(Instant.now());
            inviteRepository.save(pending);
        }
        ParentLinkInvite audit = inviteRepository.findByParentIdAndChildIdAndStatus(
                        parentId, child.getId(), ParentLinkInvite.STATUS_ACCEPTED)
                .orElseGet(() -> inviteRepository.save(ParentLinkInvite.builder()
                        .parentId(parentId)
                        .childId(child.getId())
                        .status(ParentLinkInvite.STATUS_ACCEPTED)
                        .createdAt(Instant.now())
                        .resolvedAt(Instant.now())
                        .build()));
        child.setParentId(parentId);
        userRepository.save(child);
        return InviteResult.linked(audit.getId(), child.getId(),
                "Ребёнок добавлен в семейный кабинет");
    }

    private InviteResult inviteExistingChild(UUID parentId, User child, boolean parentalConsentsAccepted,
                                             String ip, String userAgent) {
        InviteResult gate = validateChildForLink(parentId, child, parentalConsentsAccepted);
        if (gate != null) {
            return gate;
        }
        consentService.acceptParentalConsentsForChild(child.getId(), ip, userAgent);
        Optional<ParentLinkInvite> existing = inviteRepository.findByParentIdAndChildIdAndStatus(
                parentId, child.getId(), ParentLinkInvite.STATUS_PENDING);
        if (existing.isPresent()) {
            ParentLinkInvite inv = existing.get();
            return InviteResult.pending(inv.getId(), "Приглашение уже отправлено — дождитесь подтверждения ребёнка");
        }
        ParentLinkInvite inv = ParentLinkInvite.builder()
                .parentId(parentId)
                .childId(child.getId())
                .status(ParentLinkInvite.STATUS_PENDING)
                .createdAt(Instant.now())
                .build();
        inv = inviteRepository.save(inv);
        return InviteResult.pending(inv.getId(), "Приглашение отправлено. Ребёнок должен подтвердить его в своём кабинете.");
    }

    private InviteResult validateChildForLink(UUID parentId, User child, boolean parentalConsentsAccepted) {
        if (child.getId().equals(parentId)) {
            return InviteResult.error("Нельзя пригласить собственный аккаунт");
        }
        if (child.getParentId() != null) {
            if (child.getParentId().equals(parentId)) {
                return InviteResult.error("Этот ребёнок уже прикреплён к вашему аккаунту");
            }
            return InviteResult.error("Этот аккаунт уже привязан к другому родителю");
        }
        if (!ChildProfilePolicy.isChildAccount(child)) {
            return InviteResult.error("Привязка доступна только для детского аккаунта (до 14 лет)");
        }
        if (!parentalConsentsAccepted) {
            return InviteResult.error("Подтвердите согласия законного представителя");
        }
        return null;
    }

    private static String normalizeChildPublicId(String rawId) {
        if (rawId == null) {
            return "";
        }
        return rawId.trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    /** Родитель отвязывает ребёнка от семейного кабинета. */
    @Transactional
    public Optional<String> unlinkChild(UUID parentId, UUID childId) {
        if (parentId == null || childId == null) {
            return Optional.of("Некорректный запрос");
        }
        User child = userRepository.findById(childId).orElse(null);
        if (child == null) {
            return Optional.of("Ребёнок не найден");
        }
        if (child.getParentId() == null || !child.getParentId().equals(parentId)) {
            return Optional.of("Этот ребёнок не привязан к вашему аккаунту");
        }
        child.setParentId(null);
        userRepository.save(child);
        return Optional.empty();
    }

    /**
     * Родитель привязывает карту/СБП ребёнка для вывода семейных заработков.
     * Ребёнок сам реквизиты не вводит — только запрашивает разрешение.
     * Полный номер PAN не отдаём в API ответов; для выплаты хранится destination у родителя.
     */
    @Transactional
    public Optional<String> bindChildPayout(UUID parentId, UUID childId, String payoutType, String destination) {
        User child = userRepository.findById(childId).orElse(null);
        if (child == null || child.getParentId() == null || !child.getParentId().equals(parentId)) {
            return Optional.of("Ребёнок не найден");
        }
        if (!ChildProfilePolicy.isChildAccount(child)) {
            return Optional.of("Привязка детской карты только для кабинета младше 14 лет");
        }
        String type = payoutType != null ? payoutType.trim().toLowerCase() : "";
        String destDigits = destination != null ? destination.replaceAll("\\D", "") : "";
        if (!"card".equals(type) && !"sbp".equals(type)) {
            return Optional.of("Укажите тип: card или sbp");
        }
        if ("card".equals(type) && (destDigits.length() < 13 || destDigits.length() > 19)) {
            return Optional.of("Укажите номер карты (13–19 цифр)");
        }
        if ("sbp".equals(type) && (destDigits.length() < 10 || destDigits.length() > 15)) {
            return Optional.of("Укажите телефон для СБП (10–15 цифр)");
        }
        child.setChildPayoutType(type);
        child.setChildPayoutDestination(destDigits);
        if ("card".equals(type)) {
            String last4 = destDigits.substring(destDigits.length() - 4);
            child.setWalletCardLast4(last4);
            child.setWalletCardType("bank_card");
            child.setWalletCardTitle("Карта ···· " + last4);
        } else {
            child.setWalletCardLast4(null);
            child.setWalletCardType("sbp");
            String mask = destDigits.length() >= 4
                    ? "+……" + destDigits.substring(destDigits.length() - 4)
                    : "СБП";
            child.setWalletCardTitle("СБП " + mask);
        }
        child.setChildCardParentApproved(true);
        child.setChildCardLinkRequested(false);
        userRepository.save(child);
        return Optional.empty();
    }

    /**
     * Привязка карты ребёнка через уже сохранённую в ЮKassa карту родителя (primary).
     * Полный PAN не храним — в destination кладём payment_method_id ЮKassa.
     */
    @Transactional
    public Optional<String> bindChildFromParentYooKassaCard(UUID parentId, UUID childId) {
        User child = userRepository.findById(childId).orElse(null);
        if (child == null || child.getParentId() == null || !child.getParentId().equals(parentId)) {
            return Optional.of("Ребёнок не найден");
        }
        if (!ChildProfilePolicy.isChildAccount(child)) {
            return Optional.of("Привязка детской карты только для кабинета младше 14 лет");
        }
        Map<String, Object> primary = cardPaymentsService.primaryCard(parentId);
        if (!Boolean.TRUE.equals(primary.get("attached"))) {
            return Optional.of("Сначала привяжите карту через Best2Pay");
        }
        Object pmid = primary.get("payment_method_id");
        if (pmid == null || pmid.toString().isBlank()) {
            return Optional.of("Не найден способ оплаты Best2Pay");
        }
        String last4 = primary.get("last4") != null ? primary.get("last4").toString() : null;
        String title = primary.get("title") != null ? primary.get("title").toString() : null;
        String cardType = primary.get("card_type") != null ? primary.get("card_type").toString() : "bank_card";
        child.setChildPayoutType("card");
        child.setChildPayoutDestination("yk:" + pmid);
        child.setWalletCardLast4(last4);
        child.setWalletCardType(cardType != null ? cardType : "bank_card");
        child.setWalletCardTitle(title != null && !title.isBlank()
                ? title
                : (last4 != null ? "Карта ···· " + last4 : "Карта Best2Pay"));
        child.setChildCardParentApproved(true);
        child.setChildCardLinkRequested(false);
        userRepository.save(child);
        return Optional.empty();
    }

    /**
     * Родитель одобряет запрос ребёнка — без реквизитов недостаточно; нужна привязка через bindChildPayout.
     * @deprecated используйте bindChildPayout с картой/СБП
     */
    @Transactional
    public Optional<String> approveChildCard(UUID parentId, UUID childId) {
        return Optional.of("Укажите карту или СБП ребёнка: POST .../card/bind с payout_type и destination");
    }

    @Transactional
    public Optional<String> rejectChildCard(UUID parentId, UUID childId) {
        User child = userRepository.findById(childId).orElse(null);
        if (child == null || child.getParentId() == null || !child.getParentId().equals(parentId)) {
            return Optional.of("Ребёнок не найден");
        }
        child.setChildCardLinkRequested(false);
        child.setChildCardParentApproved(false);
        child.setChildPayoutType(null);
        child.setChildPayoutDestination(null);
        child.setWalletCardLast4(null);
        child.setWalletCardType(null);
        child.setWalletCardTitle(null);
        userRepository.save(child);
        return Optional.empty();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listOutgoing(UUID parentId) {
        if (parentId == null) {
            return List.of();
        }
        List<ParentLinkInvite> list = inviteRepository.findByParentIdAndStatusOrderByCreatedAtDesc(
                parentId, ParentLinkInvite.STATUS_PENDING);
        List<Map<String, Object>> out = new ArrayList<>();
        for (ParentLinkInvite inv : list) {
            User child = userRepository.findById(inv.getChildId()).orElse(null);
            out.add(toMap(inv, null, child));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listIncoming(UUID childId) {
        if (childId == null) {
            return List.of();
        }
        List<ParentLinkInvite> list = inviteRepository.findByChildIdAndStatusOrderByCreatedAtDesc(
                childId, ParentLinkInvite.STATUS_PENDING);
        List<Map<String, Object>> out = new ArrayList<>();
        for (ParentLinkInvite inv : list) {
            User parent = userRepository.findById(inv.getParentId()).orElse(null);
            out.add(toMap(inv, parent, null));
        }
        return out;
    }

    private Map<String, Object> toMap(ParentLinkInvite inv, User parent, User child) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", inv.getId().toString());
        m.put("parent_id", inv.getParentId().toString());
        m.put("child_id", inv.getChildId().toString());
        m.put("status", inv.getStatus());
        m.put("created_at", inv.getCreatedAt() != null ? inv.getCreatedAt().toString() : "");
        if (parent != null) {
            m.put("parent_display_name", UserDisplayName.from(parent));
        }
        if (child != null) {
            m.put("child_display_name", UserDisplayName.from(child));
            m.put("child_phone_last4", phoneLast4(child.getPhone()));
        }
        return m;
    }

    private static String phoneLast4(String phone) {
        if (phone == null) {
            return "";
        }
        String d = phone.replaceAll("\\D", "");
        if (d.length() < 4) {
            return d;
        }
        return d.substring(d.length() - 4);
    }

    @Transactional
    public Optional<String> accept(UUID inviteId, UUID childId) {
        ParentLinkInvite inv = inviteRepository.findById(inviteId).orElse(null);
        if (inv == null) {
            return Optional.of("Приглашение не найдено");
        }
        if (!ParentLinkInvite.STATUS_PENDING.equals(inv.getStatus())) {
            return Optional.of("Приглашение уже обработано");
        }
        if (!inv.getChildId().equals(childId)) {
            return Optional.of("Недостаточно прав");
        }
        User child = userRepository.findById(childId).orElse(null);
        if (child == null) {
            return Optional.of("Аккаунт не найден");
        }
        if (child.getParentId() != null) {
            if (child.getParentId().equals(inv.getParentId())) {
                return Optional.of("Вы уже привязаны к этому родителю");
            }
            return Optional.of("Ваш аккаунт уже привязан к другому родителю");
        }
        child.setParentId(inv.getParentId());
        userRepository.save(child);
        inv.setStatus(ParentLinkInvite.STATUS_ACCEPTED);
        inv.setResolvedAt(Instant.now());
        inviteRepository.save(inv);
        return Optional.empty();
    }

    @Transactional
    public Optional<String> reject(UUID inviteId, UUID childId) {
        ParentLinkInvite inv = inviteRepository.findById(inviteId).orElse(null);
        if (inv == null) {
            return Optional.of("Приглашение не найдено");
        }
        if (!ParentLinkInvite.STATUS_PENDING.equals(inv.getStatus())) {
            return Optional.of("Приглашение уже обработано");
        }
        if (!inv.getChildId().equals(childId)) {
            return Optional.of("Недостаточно прав");
        }
        inv.setStatus(ParentLinkInvite.STATUS_REJECTED);
        inv.setResolvedAt(Instant.now());
        inviteRepository.save(inv);
        return Optional.empty();
    }

    @Transactional
    public Optional<String> cancel(UUID inviteId, UUID parentId) {
        ParentLinkInvite inv = inviteRepository.findById(inviteId).orElse(null);
        if (inv == null) {
            return Optional.of("Приглашение не найдено");
        }
        if (!ParentLinkInvite.STATUS_PENDING.equals(inv.getStatus())) {
            return Optional.of("Приглашение уже обработано");
        }
        if (!inv.getParentId().equals(parentId)) {
            return Optional.of("Недостаточно прав");
        }
        inv.setStatus(ParentLinkInvite.STATUS_CANCELLED);
        inv.setResolvedAt(Instant.now());
        inviteRepository.save(inv);
        return Optional.empty();
    }

    public record InviteResult(boolean ok, UUID inviteId, String message, boolean linked, UUID childId) {
        public static InviteResult error(String message) {
            return new InviteResult(false, null, message, false, null);
        }

        public static InviteResult pending(UUID id, String message) {
            return new InviteResult(true, id, message, false, null);
        }

        public static InviteResult linked(UUID inviteId, UUID childId, String message) {
            return new InviteResult(true, inviteId, message, true, childId);
        }
    }
}
