package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.ChatMessage;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealChat;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.StaffAccount;
import com.solvehelp.platform.domain.SupportIncident;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserDisciplineState;
import com.solvehelp.platform.repository.ChatMessageRepository;
import com.solvehelp.platform.repository.DealChatRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.StaffAccountRepository;
import com.solvehelp.platform.repository.SupportIncidentRepository;
import com.solvehelp.platform.security.StaffPermissions;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.service.support.SupportAiHooks;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Service
@RequiredArgsConstructor
public class ChatService {

    /**
     * Как parseTaskAssignmentMode в taskMeta.ts. Обязательны {@link Pattern#UNICODE_CASE}: иначе
     * «Режим: choose» с кириллической Р не совпадает с шаблоном на «режим», promote не ставит pending_selection и дедлайн.
     */
    private static final Pattern ASSIGNMENT_MODE_AFTER_LABEL = Pattern.compile(
            "(^|\\n)\\s*режим\\s*:\\s*(\\w+)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);
    private static final Pattern CHOOSE_MODE_ANYWHERE = Pattern.compile(
            "режим\\s*:\\s*choose\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    public static final String ROLE_USER = "user";
    public static final String ROLE_SUPPORT = "support";
    public static final String ROLE_SYSTEM = "system";
    public static final String SUPPORT_SUMMON_MESSAGE =
            "Поддержка Nadoo подключится в этом чате. Пишите сюда. В крайних случаях: nadoohelp@mail.ru";
    /** Первое сообщение в личном чате поддержки (вне сделки). */
    public static final String SUPPORT_WELCOME_MESSAGE =
            "Здравствуйте, напишите пожалуйста Ваш вопрос.";

    private final DealChatRepository dealChatRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final UserRepository userRepository;
    private final TaskListingRepository taskListingRepository;
    private final RentalListingRepository rentalListingRepository;
    private final DealRepository dealRepository;
    private final SupportIncidentRepository supportIncidentRepository;
    private final NotificationService notificationService;
    private final VerificationLevelService verificationLevelService;
    private final SupportAiHooks supportAiHooks;
    private final DisciplineService disciplineService;
    private final StaffAccountRepository staffAccountRepository;

    public boolean canUseChat(UUID userId) {
        return verificationLevelService.canUseDealChat(userId);
    }

    /**
     * Аренда — один чат на объявление. Задание — чат на пару (заказчик, исполнитель): task_listing_id + responder_id.
     */
    @Transactional
    public Optional<DealChat> getOrCreateChat(UUID userId, UUID rentalListingId, UUID taskListingId, UUID responderId) {
        if (!canUseChat(userId)) return Optional.empty();
        if (rentalListingId != null) {
            return Optional.of(dealChatRepository.findByRentalListingId(rentalListingId)
                    .orElseGet(() -> dealChatRepository.save(DealChat.builder()
                            .rentalListingId(rentalListingId)
                            .build())));
        }
        if (taskListingId != null) {
            if (responderId == null) return Optional.empty();
            return getOrCreateTaskChat(userId, taskListingId, responderId);
        }
        return Optional.empty();
    }

    /**
     * Общий чат сторон сделки (аренда — на объявление, задание — заказчик↔исполнитель).
     * Для поддержки: без проверки верификации вызывающего.
     */
    @Transactional
    public Optional<DealChat> ensureDealPartyChat(Deal deal) {
        if (deal == null) {
            return Optional.empty();
        }
        if (deal.getChatId() != null) {
            DealChat existing = dealChatRepository.findById(deal.getChatId()).orElse(null);
            if (existing != null) {
                markSupportOnChat(existing, deal.getId());
                return Optional.of(existing);
            }
        }
        if (deal.getRentalListingId() != null) {
            DealChat chat = dealChatRepository.findByRentalListingId(deal.getRentalListingId())
                    .orElseGet(() -> dealChatRepository.save(DealChat.builder()
                            .rentalListingId(deal.getRentalListingId())
                            .linkedDealId(deal.getId())
                            .supportNeeded(true)
                            .build()));
            markSupportOnChat(chat, deal.getId());
            if (deal.getChatId() == null) {
                deal.setChatId(chat.getId());
                dealRepository.save(deal);
            }
            return Optional.of(chat);
        }
        if (deal.getTaskListingId() != null && deal.getExecutorId() != null) {
            DealChat chat = dealChatRepository
                    .findByTaskListingIdAndResponderId(deal.getTaskListingId(), deal.getExecutorId())
                    .orElseGet(() -> dealChatRepository.save(DealChat.builder()
                            .taskListingId(deal.getTaskListingId())
                            .responderId(deal.getExecutorId())
                            .linkedDealId(deal.getId())
                            .supportNeeded(true)
                            .build()));
            markSupportOnChat(chat, deal.getId());
            if (deal.getChatId() == null) {
                deal.setChatId(chat.getId());
                dealRepository.save(deal);
            }
            return Optional.of(chat);
        }
        return Optional.empty();
    }

    private void markSupportOnChat(DealChat chat, UUID dealId) {
        chat.setSupportNeeded(true);
        if (chat.getSupportJoinedAt() == null) {
            chat.setSupportJoinedAt(Instant.now());
        }
        if (dealId != null && chat.getLinkedDealId() == null) {
            chat.setLinkedDealId(dealId);
        }
        dealChatRepository.save(chat);
    }

    /**
     * Чат родитель ↔ привязанный ребёнок. Доступно только если один пользователь — родитель другого ({@code users.parent_id}).
     */
    @Transactional
    public Optional<DealChat> getOrCreateFamilyChat(UUID userId, UUID peerUserId) {
        if (!canUseChat(userId) || peerUserId == null) {
            return Optional.empty();
        }
        User self = userRepository.findById(userId).orElse(null);
        User peer = userRepository.findById(peerUserId).orElse(null);
        if (self == null || peer == null) {
            return Optional.empty();
        }
        UUID parentId;
        UUID childId;
        if (peer.getParentId() != null && peer.getParentId().equals(userId)) {
            parentId = userId;
            childId = peerUserId;
        } else if (self.getParentId() != null && self.getParentId().equals(peerUserId)) {
            parentId = peerUserId;
            childId = userId;
        } else {
            return Optional.empty();
        }
        return dealChatRepository.findByFamilyParentIdAndFamilyChildId(parentId, childId)
                .or(() -> Optional.of(dealChatRepository.save(DealChat.builder()
                        .familyParentId(parentId)
                        .familyChildId(childId)
                        .build())));
    }

    @Transactional
    protected Optional<DealChat> getOrCreateTaskChat(UUID userId, UUID taskListingId, UUID responderId) {
        TaskListing task = taskListingRepository.findById(taskListingId).orElse(null);
        if (task == null) return Optional.empty();
        String st = task.getListingStatus() != null ? task.getListingStatus() : "open";
        if ("archived".equals(st)) return Optional.empty();
        UUID customerId = task.getCustomerId();
        if (responderId.equals(customerId)) return Optional.empty();
        if (!userId.equals(customerId) && !userId.equals(responderId)) return Optional.empty();

        Optional<DealChat> existing = dealChatRepository.findByTaskListingIdAndResponderId(taskListingId, responderId);
        if (existing.isPresent()) {
            // Повторный заход: статус мог остаться open — догоняем pending_selection/active
            taskListingRepository.findById(taskListingId).ifPresent(this::promoteListingFromOpenIfNeeded);
            return existing;
        }
        // Новый отклик — нельзя обойти блокировку дисциплины через чат.
        if (userId.equals(responderId)
                && disciplineService.isBlocked(responderId, UserDisciplineState.SCALE_TASK)) {
            return Optional.empty();
        }
        DealChat saved = dealChatRepository.save(DealChat.builder()
                .taskListingId(taskListingId)
                .responderId(responderId)
                .build());

        taskListingRepository.findById(taskListingId).ifPresent(this::promoteListingFromOpenIfNeeded);

        if (userId.equals(responderId)) {
            notificationService.notifyTaskResponded(customerId, taskListingId, responderId, saved.getId());
        }

        return Optional.of(saved);
    }

    public enum WithdrawTaskResponseOutcome {
        OK, NOT_FOUND, CONFLICT
    }

    /**
     * Исполнитель отзывает отклик до выбора заказчиком: удаляются сообщения и чат по паре (задание, откликнувшийся).
     * Если откликов не осталось и нет «живой» сделки по объявлению — статус снова {@code open}, дедлайн выбора сбрасывается.
     */
    @Transactional
    public WithdrawTaskResponseOutcome withdrawTaskResponse(UUID userId, UUID taskListingId) {
        TaskListing task = taskListingRepository.findById(taskListingId).orElse(null);
        if (task == null) {
            return WithdrawTaskResponseOutcome.NOT_FOUND;
        }
        String st = task.getListingStatus() != null ? task.getListingStatus() : "open";
        if ("archived".equals(st)) {
            return WithdrawTaskResponseOutcome.NOT_FOUND;
        }
        DealChat chat = dealChatRepository.findByTaskListingIdAndResponderId(taskListingId, userId).orElse(null);
        if (chat == null) {
            return WithdrawTaskResponseOutcome.NOT_FOUND;
        }
        boolean openAsThisExecutor = dealRepository.findByTaskListingId(taskListingId).stream()
                .filter(d -> "task".equals(d.getDealType()))
                .anyMatch(d -> userId.equals(d.getExecutorId())
                        && List.of("draft", "active", "pending_confirmation", "pending_payment", "pending_escrow").contains(d.getStatus()));
        if (openAsThisExecutor) {
            return WithdrawTaskResponseOutcome.CONFLICT;
        }
        UUID customerId = task.getCustomerId();
        chatMessageRepository.deleteByChatId(chat.getId());
        dealChatRepository.delete(chat);
        notificationService.notifyTaskResponseWithdrawn(customerId, taskListingId, userId);

        long remainingChats = dealChatRepository.countByTaskListingId(taskListingId);
        boolean openPipeline = dealRepository.existsByTaskListingIdAndStatusIn(taskListingId,
                List.of("draft", "active", "pending_confirmation", "pending_payment", "pending_escrow"));
        if (remainingChats == 0 && !openPipeline) {
            task.setListingStatus("open");
            task.setExecutorSelectionDeadlineAt(null);
            taskListingRepository.save(task);
        }
        return WithdrawTaskResponseOutcome.OK;
    }

    /**
     * Пока объявление в open — переводим в pending_selection (choose) или active (first) после отклика.
     * Если уже pending_selection, но дедлайн пуст (старые данные / гонка) — догоняем дедлайн для таймера выбора.
     */
    private void promoteListingFromOpenIfNeeded(TaskListing task) {
        String st = task.getListingStatus() != null ? task.getListingStatus() : "open";
        String desc = task.getDescription() != null ? task.getDescription() : "";
        boolean chooseMode = isChooseAssignmentMode(desc);
        if ("open".equals(st)) {
            if (chooseMode) {
                task.setListingStatus("pending_selection");
                if (task.getExecutorSelectionDeadlineAt() == null) {
                    task.setExecutorSelectionDeadlineAt(Instant.now().plus(30, ChronoUnit.MINUTES));
                }
            } else {
                task.setListingStatus("active");
            }
            taskListingRepository.save(task);
            return;
        }
        if ("pending_selection".equals(st) && chooseMode && task.getExecutorSelectionDeadlineAt() == null) {
            task.setExecutorSelectionDeadlineAt(Instant.now().plus(30, ChronoUnit.MINUTES));
            taskListingRepository.save(task);
        }
    }

    /**
     * Режим «Выбор исполнителя» в тексте объявления (для списков заказчика, фильтров и т.д.).
     */
    public boolean isChooseAssignmentModeDescription(String description) {
        return isChooseAssignmentMode(description);
    }

    /** Согласовано с frontend/lib/taskMeta.ts — устойчивый разбор «Режим: choose». */
    private static boolean isChooseAssignmentMode(String description) {
        if (description == null || description.isBlank()) {
            return false;
        }
        String norm = description.replace('\r', '\n');
        Matcher m = ASSIGNMENT_MODE_AFTER_LABEL.matcher(norm);
        if (m.find()) {
            String mode = m.group(2);
            if (mode != null && "choose".equalsIgnoreCase(mode.trim())) {
                return true;
            }
        }
        return CHOOSE_MODE_ANYWHERE.matcher(norm).find();
    }

    public Optional<DealChat> getChatIfParticipant(UUID chatId, UUID userId) {
        return dealChatRepository.findById(chatId).filter(c -> canAccessChat(userId, c));
    }

    public boolean canAccessChat(UUID userId, DealChat c) {
        if (userId != null && userId.equals(c.getSupportRequesterId())) {
            return true;
        }
        User accessor = userId != null ? userRepository.findById(userId).orElse(null) : null;
        if (accessor != null && "ADMIN".equals(accessor.getRole())) {
            return true;
        }
        if (accessor == null && userId != null
                && (isStaffWith(userId, StaffPermissions.Permission.INBOX_VIEW)
                || isStaffWith(userId, StaffPermissions.Permission.DEALS_VIEW))) {
            return true;
        }
        if (c.getTaskListingId() != null && c.getResponderId() != null) {
            TaskListing t = taskListingRepository.findById(c.getTaskListingId()).orElse(null);
            if (t == null) return false;
            return userId.equals(t.getCustomerId()) || userId.equals(c.getResponderId());
        }
        if (c.getRentalListingId() != null) {
            UUID rid = c.getRentalListingId();
            RentalListing r = rentalListingRepository.findById(rid).orElse(null);
            if (r == null) return false;
            if (userId.equals(r.getOwnerId())) return true;
            if (dealRepository.isUserInRentalDeal(rid, userId)) return true;
            List<ChatMessage> msgs = chatMessageRepository.findByChatIdOrderBySentAtAsc(c.getId());
            if (msgs.isEmpty()) return true;
            return msgs.stream().anyMatch(m -> m.getSenderId().equals(userId));
        }
        if (c.getFamilyParentId() != null && c.getFamilyChildId() != null) {
            return userId.equals(c.getFamilyParentId()) || userId.equals(c.getFamilyChildId());
        }
        return false;
    }

    @Transactional
    public Optional<DealChat> getOrCreateSupportChat(UUID userId) {
        // Личная поддержка вне сделки — любому авторизованному (без порога deal-chat).
        if (userId == null) {
            return Optional.empty();
        }
        return dealChatRepository.findBySupportRequesterId(userId)
                .or(() -> Optional.of(dealChatRepository.save(DealChat.builder()
                        .supportRequesterId(userId)
                        .supportNeeded(true)
                        .supportJoinedAt(Instant.now())
                        .build())));
    }

    /** Пометить личный support-чат как ожидающий ответа специалиста. */
    @Transactional
    public void markSupportNeeded(UUID chatId) {
        DealChat chat = dealChatRepository.findById(chatId).orElse(null);
        if (chat == null) return;
        chat.setSupportNeeded(true);
        if (chat.getSupportJoinedAt() == null) {
            chat.setSupportJoinedAt(Instant.now());
        }
        dealChatRepository.save(chat);
    }

    public void alertAdminsAboutSupport(UUID chatId, UUID fromUserId, String preview) {
        notifyAdminsAboutSupport(chatId, fromUserId, preview);
    }

    public boolean chatHasMessages(UUID chatId) {
        if (chatId == null) return false;
        return !chatMessageRepository.findByChatIdOrderBySentAtAsc(chatId).isEmpty();
    }

    /**
     * Пользователь вызывает поддержку в чате (сделка или личный support-чат).
     */
    @Transactional
    public Optional<SupportIncident> summonSupport(UUID userId, UUID chatId, UUID optionalDealId) {
        return summonSupport(userId, chatId, optionalDealId, null, null, null, null);
    }

    @Transactional
    public Optional<SupportIncident> summonSupport(UUID userId, UUID chatId, UUID optionalDealId,
                                                   String incidentType, String title,
                                                   UUID depositClaimId, java.math.BigDecimal amountRub) {
        DealChat chat = dealChatRepository.findById(chatId).orElse(null);
        if (chat == null || !canAccessChat(userId, chat)) {
            return Optional.empty();
        }
        if (!canUseChat(userId) && !isAdmin(userId)) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        chat.setSupportNeeded(true);
        if (chat.getSupportJoinedAt() == null) {
            chat.setSupportJoinedAt(now);
        }
        if (optionalDealId != null) {
            chat.setLinkedDealId(optionalDealId);
        }
        dealChatRepository.save(chat);

        List<String> openStatuses = List.of(SupportIncident.STATUS_OPEN, SupportIncident.STATUS_IN_PROGRESS);
        SupportIncident incident = supportIncidentRepository
                .findFirstByChatIdAndStatusInOrderByCreatedAtDesc(chatId, openStatuses)
                .orElse(null);
        if (incident == null && depositClaimId != null) {
            incident = supportIncidentRepository
                    .findFirstByDepositClaimIdAndStatusInOrderByCreatedAtDesc(depositClaimId, openStatuses)
                    .orElse(null);
            if (incident != null && incident.getChatId() == null) {
                incident.setChatId(chatId);
            }
        }
        if (incident == null && optionalDealId != null) {
            incident = supportIncidentRepository
                    .findFirstByDealIdAndIncidentTypeAndStatusInOrderByCreatedAtDesc(
                            optionalDealId, SupportIncident.TYPE_DEAL_DISPUTE, openStatuses)
                    .orElse(null);
            if (incident != null && incident.getChatId() == null) {
                incident.setChatId(chatId);
            }
        }
        if (incident == null) {
            UUID dealId = optionalDealId != null ? optionalDealId : chat.getLinkedDealId();
            String type = incidentType != null && !incidentType.isBlank()
                    ? incidentType
                    : (dealId != null ? SupportIncident.TYPE_DEAL_DISPUTE : SupportIncident.TYPE_SUPPORT_THREAD);
            String resolvedTitle = title != null && !title.isBlank()
                    ? title
                    : defaultSupportTitle(dealId);
            if (resolvedTitle.length() > 300) {
                resolvedTitle = resolvedTitle.substring(0, 300);
            }
            incident = supportIncidentRepository.save(SupportIncident.builder()
                    .incidentType(type)
                    .status(SupportIncident.STATUS_OPEN)
                    .title(resolvedTitle)
                    .chatId(chatId)
                    .dealId(dealId)
                    .depositClaimId(depositClaimId)
                    .amountRub(amountRub)
                    .openedByUserId(userId)
                    .build());
        } else {
            if (optionalDealId != null && incident.getDealId() == null) {
                incident.setDealId(optionalDealId);
            }
            if (depositClaimId != null) {
                incident.setDepositClaimId(depositClaimId);
            }
            if (incidentType != null && !incidentType.isBlank()) {
                incident.setIncidentType(incidentType);
            }
            if (title != null && !title.isBlank()) {
                incident.setTitle(title.length() > 300 ? title.substring(0, 300) : title);
            }
            if (amountRub != null) {
                incident.setAmountRub(amountRub);
            }
            incident.setUpdatedAt(now);
            supportIncidentRepository.save(incident);
        }

        sendSystemMessage(chatId, userId, SUPPORT_SUMMON_MESSAGE);
        notifyAdminsAboutSupport(chatId, userId, "Пользователь вызвал поддержку");
        supportAiHooks.onSupportJoined(chatId, incident.getId());
        return Optional.of(incident);
    }

    private String defaultSupportTitle(UUID dealId) {
        if (dealId == null) {
            return "Обращение в поддержку";
        }
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null) {
            return "Обращение по сделке";
        }
        if (d.getRentalListingId() != null) {
            String listing = rentalListingRepository.findById(d.getRentalListingId())
                    .map(RentalListing::getTitle).orElse("");
            if (!listing.isBlank()) {
                String shortTitle = listing.length() > 80 ? listing.substring(0, 80) + "…" : listing;
                return "Обращение по аренде «" + shortTitle + "»";
            }
            return "Обращение по аренде";
        }
        if (d.getTaskListingId() != null) {
            String desc = taskListingRepository.findById(d.getTaskListingId())
                    .map(TaskListing::getDescription).orElse("");
            String first = firstLine(desc);
            if (!first.isBlank()) {
                String shortTitle = first.length() > 80 ? first.substring(0, 80) + "…" : first;
                return "Обращение по заданию «" + shortTitle + "»";
            }
            return "Обращение по заданию";
        }
        return "Обращение по сделке";
    }

    private static String firstLine(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String t = text.trim();
        int nl = t.indexOf('\n');
        return nl < 0 ? t : t.substring(0, nl).trim();
    }

    /** Пользователь с ролью ADMIN или активный сотрудник, которому доступны обращения. */
    private boolean isAdmin(UUID userId) {
        if (userId == null) {
            return false;
        }
        if (userRepository.findById(userId).map(u -> "ADMIN".equals(u.getRole())).orElse(false)) {
            return true;
        }
        return isStaffWith(userId, StaffPermissions.Permission.INBOX_ACT);
    }

    private boolean isStaffWith(UUID staffId, StaffPermissions.Permission permission) {
        return staffAccountRepository.findById(staffId)
                .filter(StaffAccount::isActive)
                .map(s -> StaffPermissions.has(s.getRole(), permission))
                .orElse(false);
    }

    private void notifyAdminsAboutSupport(UUID chatId, UUID fromUserId, String preview) {
        String name = userRepository.findById(fromUserId).map(ChatService::displayName).orElse("Пользователь");
        UUID incidentId = supportIncidentRepository
                .findFirstByChatIdAndStatusInOrderByCreatedAtDesc(chatId,
                        List.of(SupportIncident.STATUS_OPEN, SupportIncident.STATUS_IN_PROGRESS))
                .map(SupportIncident::getId)
                .orElse(null);
        notificationService.notifyAdminsSupportAppeal(incidentId, chatId, fromUserId, name, preview);
    }

    public List<ChatMessage> getMessages(UUID chatId, UUID userId) {
        return getMessages(chatId, userId, null);
    }

    public List<ChatMessage> getMessages(UUID chatId, UUID userId, Instant after) {
        DealChat chat = dealChatRepository.findById(chatId).orElse(null);
        if (chat == null || !canAccessChat(userId, chat)) return List.of();
        if (after != null) {
            return chatMessageRepository.findByChatIdAndSentAtAfterOrderBySentAtAsc(chatId, after);
        }
        return chatMessageRepository.findByChatIdOrderBySentAtAsc(chatId);
    }

    @Transactional
    public Optional<ChatMessage> sendMessage(UUID chatId, UUID userId, String body) {
        DealChat chat = dealChatRepository.findById(chatId).orElse(null);
        if (chat == null || !canAccessChat(userId, chat)) return Optional.empty();
        if (!canUseChat(userId) && !isAdmin(userId)) return Optional.empty();
        ChatMessage m = ChatMessage.builder()
                .chatId(chatId)
                .senderId(userId)
                .senderRole(ROLE_USER)
                .body(body)
                .build();
        ChatMessage saved = chatMessageRepository.save(m);
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("support_needed", chat.isSupportNeeded());
        ctx.put("support_requester_id", chat.getSupportRequesterId());
        ctx.put("linked_deal_id", chat.getLinkedDealId());
        supportAiHooks.onUserMessage(chatId, saved.getId(), body, ctx);

        resolvePeerUserIdForNotification(chat, userId).ifPresent(recipientId -> {
            User sender = userRepository.findById(userId).orElse(null);
            notificationService.notifyNewChatMessage(recipientId, chatId, displayName(sender), body);
        });
        if ((chat.getSupportRequesterId() != null || chat.isSupportNeeded()) && !isAdmin(userId)) {
            notifyAdminsAboutSupport(chatId, userId, body);
        }
        return Optional.of(saved);
    }

    @Transactional
    public Optional<ChatMessage> sendSupportMessage(UUID adminId, UUID chatId, String body) {
        if (adminId == null || body == null || body.isBlank()) {
            return Optional.empty();
        }
        if (!isAdmin(adminId)) {
            return Optional.empty();
        }
        DealChat chat = dealChatRepository.findById(chatId).orElse(null);
        if (chat == null) {
            return Optional.empty();
        }
        chat.setSupportNeeded(true);
        if (chat.getSupportJoinedAt() == null) {
            chat.setSupportJoinedAt(Instant.now());
        }
        dealChatRepository.save(chat);

        ChatMessage saved = chatMessageRepository.save(ChatMessage.builder()
                .chatId(chatId)
                .senderId(adminId)
                .senderRole(ROLE_SUPPORT)
                .body(body.trim())
                .build());

        for (UUID recipientId : resolveParticipantIds(chat)) {
            if (recipientId.equals(adminId)) continue;
            notificationService.notifyNewChatMessage(recipientId, chatId, "Поддержка Nadoo", body.trim());
        }

        supportIncidentRepository
                .findFirstByChatIdAndStatusInOrderByCreatedAtDesc(chatId,
                        List.of(SupportIncident.STATUS_OPEN, SupportIncident.STATUS_IN_PROGRESS))
                .ifPresent(inc -> {
                    if (SupportIncident.STATUS_OPEN.equals(inc.getStatus())) {
                        inc.setStatus(SupportIncident.STATUS_IN_PROGRESS);
                    }
                    if (inc.getAssigneeAdminId() == null) {
                        inc.setAssigneeAdminId(adminId);
                    }
                    supportIncidentRepository.save(inc);
                });
        return Optional.of(saved);
    }

    @Transactional
    public Optional<ChatMessage> sendSystemMessage(UUID chatId, String body) {
        DealChat chat = dealChatRepository.findById(chatId).orElse(null);
        if (chat == null) {
            return Optional.empty();
        }
        UUID senderId = chat.getSupportRequesterId();
        if (senderId == null) {
            senderId = userRepository.findFirstByRoleOrderByRegisteredAtAsc("ADMIN")
                    .map(User::getId)
                    .orElse(null);
        }
        if (senderId == null) {
            return Optional.empty();
        }
        return sendSystemMessage(chatId, senderId, body);
    }

    @Transactional
    public Optional<ChatMessage> sendSystemMessage(UUID chatId, UUID triggeredByUserId, String body) {
        if (chatId == null || triggeredByUserId == null || body == null || body.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(chatMessageRepository.save(ChatMessage.builder()
                .chatId(chatId)
                .senderId(triggeredByUserId)
                .senderRole(ROLE_SYSTEM)
                .body(body.trim())
                .build()));
    }

    /** Участники чата (без админов по роли — только стороны сделки / support requester). */
    public Set<UUID> resolveParticipantIds(DealChat chat) {
        Set<UUID> ids = new HashSet<>();
        if (chat.getSupportRequesterId() != null) {
            ids.add(chat.getSupportRequesterId());
        }
        if (chat.getFamilyParentId() != null) ids.add(chat.getFamilyParentId());
        if (chat.getFamilyChildId() != null) ids.add(chat.getFamilyChildId());
        if (chat.getTaskListingId() != null && chat.getResponderId() != null) {
            ids.add(chat.getResponderId());
            taskListingRepository.findById(chat.getTaskListingId())
                    .map(TaskListing::getCustomerId)
                    .ifPresent(ids::add);
        }
        if (chat.getRentalListingId() != null) {
            rentalListingRepository.findById(chat.getRentalListingId())
                    .map(RentalListing::getOwnerId)
                    .ifPresent(ids::add);
            chatMessageRepository.findByChatIdOrderBySentAtAsc(chat.getId()).stream()
                    .map(ChatMessage::getSenderId)
                    .forEach(ids::add);
            dealRepository.findFirstByRentalListingIdOrderByStartedAtDesc(chat.getRentalListingId())
                    .ifPresent(d -> {
                        if (d.getTenantId() != null) ids.add(d.getTenantId());
                        if (d.getLandlordId() != null) ids.add(d.getLandlordId());
                    });
        }
        return ids;
    }

    /** Получатель push-уведомления о сообщении — второй участник чата (не отправитель). */
    private Optional<UUID> resolvePeerUserIdForNotification(DealChat chat, UUID senderId) {
        if (chat.getTaskListingId() != null && chat.getResponderId() != null) {
            TaskListing t = taskListingRepository.findById(chat.getTaskListingId()).orElse(null);
            if (t == null) {
                return Optional.empty();
            }
            if (senderId.equals(t.getCustomerId())) {
                return Optional.of(chat.getResponderId());
            }
            if (senderId.equals(chat.getResponderId())) {
                return Optional.of(t.getCustomerId());
            }
            return Optional.empty();
        }
        if (chat.getRentalListingId() != null) {
            UUID rid = chat.getRentalListingId();
            RentalListing r = rentalListingRepository.findById(rid).orElse(null);
            if (r == null) {
                return Optional.empty();
            }
            UUID ownerId = r.getOwnerId();
            if (senderId.equals(ownerId)) {
                Optional<UUID> fromMsg = chatMessageRepository.findByChatIdOrderBySentAtAsc(chat.getId()).stream()
                        .map(ChatMessage::getSenderId)
                        .filter(uid -> !uid.equals(ownerId))
                        .findFirst();
                if (fromMsg.isPresent()) {
                    return fromMsg;
                }
                return dealRepository.findFirstByRentalListingIdOrderByStartedAtDesc(rid)
                        .map(Deal::getTenantId)
                        .filter(Objects::nonNull);
            }
            return Optional.of(ownerId);
        }
        if (chat.getFamilyParentId() != null && chat.getFamilyChildId() != null) {
            if (senderId.equals(chat.getFamilyParentId())) {
                return Optional.of(chat.getFamilyChildId());
            }
            if (senderId.equals(chat.getFamilyChildId())) {
                return Optional.of(chat.getFamilyParentId());
            }
        }
        if (chat.getSupportRequesterId() != null && !senderId.equals(chat.getSupportRequesterId())) {
            return Optional.of(chat.getSupportRequesterId());
        }
        return Optional.empty();
    }

    public List<DealChat> findChatsForUser(UUID userId) {
        return dealChatRepository.findAll().stream()
                .filter(c -> canAccessChat(userId, c))
                .toList();
    }

    public List<DealChatsForTaskRow> listTaskChatsForOwner(UUID taskListingId, UUID userId) {
        TaskListing t = taskListingRepository.findById(taskListingId).orElse(null);
        if (t == null || !userId.equals(t.getCustomerId())) return List.of();
        return dealChatRepository.findByTaskListingIdOrderByCreatedAtAsc(taskListingId).stream()
                .map(c -> new DealChatsForTaskRow(c.getId(), c.getResponderId()))
                .toList();
    }

    public record DealChatsForTaskRow(UUID chatId, UUID responderId) {
    }

    public Optional<Map<String, Object>> getChatSummary(UUID chatId, UUID userId) {
        return getChatIfParticipant(chatId, userId).map(c -> {
            Map<String, Object> m = new HashMap<>();
            m.put("id", c.getId().toString());
            m.put("created_at", c.getCreatedAt().toString());
            m.put("rental_listing_id", c.getRentalListingId() != null ? c.getRentalListingId().toString() : null);
            m.put("task_listing_id", c.getTaskListingId() != null ? c.getTaskListingId().toString() : null);
            m.put("responder_id", c.getResponderId() != null ? c.getResponderId().toString() : null);
            m.put("family_parent_id", c.getFamilyParentId() != null ? c.getFamilyParentId().toString() : null);
            m.put("family_child_id", c.getFamilyChildId() != null ? c.getFamilyChildId().toString() : null);
            m.put("support_needed", c.isSupportNeeded());
            m.put("support_requester_id",
                    c.getSupportRequesterId() != null ? c.getSupportRequesterId().toString() : null);
            m.put("linked_deal_id", c.getLinkedDealId() != null ? c.getLinkedDealId().toString() : null);
            m.put("ai_assisted", c.isAiAssisted());
            m.put("chat_kind", resolveChatKind(c));
            UUID peerId = null;
            if (c.getSupportRequesterId() != null
                    && c.getRentalListingId() == null
                    && c.getTaskListingId() == null
                    && c.getFamilyParentId() == null) {
                if (!userId.equals(c.getSupportRequesterId())) {
                    peerId = c.getSupportRequesterId();
                } else {
                    m.put("peer_display_name", "Поддержка Nadoo");
                    m.put("peer_avatar_url", "");
                }
            } else if (c.getTaskListingId() != null && c.getResponderId() != null) {
                TaskListing t = taskListingRepository.findById(c.getTaskListingId()).orElse(null);
                if (t != null) {
                    if (userId.equals(t.getCustomerId())) {
                        peerId = c.getResponderId();
                    } else if (userId.equals(c.getResponderId())) {
                        peerId = t.getCustomerId();
                    }
                }
            } else if (c.getRentalListingId() != null) {
                RentalListing r = rentalListingRepository.findById(c.getRentalListingId()).orElse(null);
                if (r != null) {
                    if (userId.equals(r.getOwnerId())) {
                        peerId = chatMessageRepository.findByChatIdOrderBySentAtAsc(c.getId()).stream()
                                .map(ChatMessage::getSenderId)
                                .filter(uid -> !uid.equals(r.getOwnerId()))
                                .findFirst()
                                .orElse(null);
                    } else {
                        peerId = r.getOwnerId();
                    }
                }
            } else if (c.getFamilyParentId() != null && c.getFamilyChildId() != null) {
                if (userId.equals(c.getFamilyParentId())) {
                    peerId = c.getFamilyChildId();
                } else if (userId.equals(c.getFamilyChildId())) {
                    peerId = c.getFamilyParentId();
                }
            }
            if (peerId != null) {
                m.put("peer_user_id", peerId.toString());
                userRepository.findById(peerId).ifPresent(u -> {
                    m.put("peer_first_name", u.getFirstName() != null ? u.getFirstName() : "");
                    m.put("peer_last_name", u.getLastName() != null ? u.getLastName() : "");
                    m.put("peer_display_name", displayName(u));
                    m.put("peer_avatar_url", u.getAvatarUrl() != null ? u.getAvatarUrl() : "");
                });
            }
            return m;
        });
    }

    public static String resolveChatKind(DealChat c) {
        if (c.getRentalListingId() != null) return "rental";
        if (c.getTaskListingId() != null) return "task";
        if (c.getFamilyParentId() != null) return "family";
        if (c.getSupportRequesterId() != null) return "support";
        return "support";
    }

    private static String displayName(User u) {
        String fn = u.getFirstName() != null ? u.getFirstName().trim() : "";
        String ln = u.getLastName() != null ? u.getLastName().trim() : "";
        String both = (fn + " " + ln).trim();
        if (!both.isEmpty()) return both;
        if (u.getPhone() != null && !u.getPhone().isBlank()) return u.getPhone();
        return "Пользователь";
    }
}
