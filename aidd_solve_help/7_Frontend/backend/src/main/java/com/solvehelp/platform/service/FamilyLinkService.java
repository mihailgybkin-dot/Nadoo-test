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
    public InviteResult inviteByChildPublicId(UUID parentId, String rawId) {
        if (parentId == null) {
            return InviteResult.error("Не авторизован");
        }
        String code = rawId != null ? rawId.trim().toUpperCase(Locale.ROOT) : "";
        if (code.isBlank()) {
            return InviteResult.error("Введите детский ID (например ND-ABC123)");
        }
        Optional<User> childOpt = userRepository.findByChildPublicId(code);
        if (childOpt.isEmpty()) {
            return InviteResult.error("Аккаунт с таким детским ID не найден");
        }
        return inviteExistingChild(parentId, childOpt.get());
    }

    @Transactional
    public InviteResult inviteByPhone(UUID parentId, String rawPhone) {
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
        return inviteExistingChild(parentId, childOpt.get());
    }

    private InviteResult inviteExistingChild(UUID parentId, User child) {
        if (child.getId().equals(parentId)) {
            return InviteResult.error("Нельзя пригласить собственный аккаунт");
        }
        if (child.getParentId() != null) {
            if (child.getParentId().equals(parentId)) {
                return InviteResult.error("Этот ребёнок уже прикреплён к вашему аккаунту");
            }
            return InviteResult.error("Этот аккаунт уже привязан к другому родителю");
        }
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

    @Transactional
    public Optional<String> approveChildCard(UUID parentId, UUID childId) {
        return approveChildCard(parentId, childId, null);
    }

    @Transactional
    public Optional<String> approveChildCard(UUID parentId, UUID childId, String demoCardNumber) {
        User child = userRepository.findById(childId).orElse(null);
        if (child == null || child.getParentId() == null || !child.getParentId().equals(parentId)) {
            return Optional.of("Ребёнок не найден");
        }
        String card = normalizeDemoCard(demoCardNumber);
        if (!child.isChildCardLinkRequested() && card.isBlank()) {
            return Optional.of("Ребёнок не запрашивал привязку карты");
        }
        if (!card.isBlank() && (card.length() < 12 || card.length() > 19)) {
            return Optional.of("Введите номер карты от 12 до 19 цифр");
        }
        child.setChildCardParentApproved(true);
        child.setChildCardLinkRequested(false);
        if (!card.isBlank()) {
            child.setChildDemoCardNumber(maskCard(card));
            child.setChildDemoCardConfirmedAt(Instant.now());
        }
        userRepository.save(child);
        return Optional.empty();
    }

    @Transactional
    public Optional<String> rejectChildCard(UUID parentId, UUID childId) {
        User child = userRepository.findById(childId).orElse(null);
        if (child == null || child.getParentId() == null || !child.getParentId().equals(parentId)) {
            return Optional.of("Ребёнок не найден");
        }
        child.setChildCardLinkRequested(false);
        child.setChildCardParentApproved(false);
        child.setChildDemoCardNumber(null);
        child.setChildDemoCardConfirmedAt(null);
        userRepository.save(child);
        return Optional.empty();
    }

    private static String normalizeDemoCard(String raw) {
        return raw != null ? raw.replaceAll("\\D", "") : "";
    }

    private static String maskCard(String digits) {
        String tail = digits.length() > 4 ? digits.substring(digits.length() - 4) : digits;
        return "•••• " + tail;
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

    public record InviteResult(boolean ok, UUID inviteId, String message) {
        public static InviteResult error(String message) {
            return new InviteResult(false, null, message);
        }

        public static InviteResult pending(UUID id, String message) {
            return new InviteResult(true, id, message);
        }
    }
}
