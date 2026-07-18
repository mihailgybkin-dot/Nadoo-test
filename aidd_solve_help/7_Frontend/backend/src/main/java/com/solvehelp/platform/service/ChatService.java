package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.ChatMessage;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealChat;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.ChatMessageRepository;
import com.solvehelp.platform.repository.DealChatRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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

    private final DealChatRepository dealChatRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final UserRepository userRepository;
    private final TaskListingRepository taskListingRepository;
    private final RentalListingRepository rentalListingRepository;
    private final DealRepository dealRepository;
    private final NotificationService notificationService;
    private final VerificationLevelService verificationLevelService;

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
        if (!canUseChat(userId)) return Optional.empty();
        ChatMessage m = ChatMessage.builder()
                .chatId(chatId)
                .senderId(userId)
                .body(body)
                .build();
        ChatMessage saved = chatMessageRepository.save(m);
        resolvePeerUserIdForNotification(chat, userId).ifPresent(recipientId -> {
            User sender = userRepository.findById(userId).orElse(null);
            notificationService.notifyNewChatMessage(recipientId, chatId, displayName(sender), body);
        });
        return Optional.of(saved);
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
            UUID peerId = null;
            if (c.getTaskListingId() != null && c.getResponderId() != null) {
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
                });
            }
            return m;
        });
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
