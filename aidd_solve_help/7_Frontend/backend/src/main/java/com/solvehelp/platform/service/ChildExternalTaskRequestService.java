package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.ChildExternalTaskRequest;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealChat;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.ChildExternalTaskRequestRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ChildExternalTaskRequestService {

    private final UserRepository userRepository;
    private final TaskListingRepository taskListingRepository;
    private final ChildExternalTaskRequestRepository requestRepository;
    private final DealRepository dealRepository;
    private final DealsService dealsService;
    private final ChatService chatService;
    private final NotificationService notificationService;

    @Transactional
    public Optional<String> createRequest(UUID childId, UUID taskListingId) {
        User child = userRepository.findById(childId).orElse(null);
        if (child == null || child.getParentId() == null) {
            return Optional.of("Доступно только для аккаунта ребёнка с привязанным родителем");
        }
        UUID parentId = child.getParentId();
        TaskListing task = taskListingRepository.findById(taskListingId).orElse(null);
        if (task == null) {
            return Optional.of("Объявление не найдено");
        }
        if (childId.equals(task.getCustomerId())) {
            return Optional.of("Нельзя откликнуться на своё объявление");
        }
        String st = task.getListingStatus() != null ? task.getListingStatus() : "open";
        if ("archived".equals(st)) {
            return Optional.of("Объявление снято с публикации");
        }
        if (childAlreadyInDeal(taskListingId, childId)) {
            return Optional.of("Вы уже откликались на это задание");
        }
        if (listingTakenByOtherExecutor(taskListingId)) {
            return Optional.of("По этому заданию уже выбран исполнитель");
        }
        if (requestRepository.findByTaskListingIdAndChildIdAndStatus(taskListingId, childId, "pending").isPresent()) {
            return Optional.of("Запрос уже отправлен родителю");
        }
        ChildExternalTaskRequest r = ChildExternalTaskRequest.builder()
                .taskListingId(taskListingId)
                .childId(childId)
                .parentId(parentId)
                .status("pending")
                .build();
        requestRepository.save(r);
        notificationService.notifyParentChildExternalTaskRequest(parentId, childId, taskListingId, r.getId());
        return Optional.empty();
    }

    public List<Map<String, Object>> listPendingForParent(UUID parentId) {
        return requestRepository.findByParentIdAndStatusOrderByCreatedAtDesc(parentId, "pending").stream()
                .map(this::toMap)
                .collect(Collectors.toList());
    }

    @Transactional
    public Optional<String> approve(UUID parentId, UUID requestId) {
        ChildExternalTaskRequest r = requestRepository.findByIdAndParentId(requestId, parentId).orElse(null);
        if (r == null) {
            return Optional.of("Запрос не найден");
        }
        if (!"pending".equals(r.getStatus())) {
            return Optional.of("Запрос уже обработан");
        }
        UUID taskListingId = r.getTaskListingId();
        UUID childId = r.getChildId();
        TaskListing task = taskListingRepository.findById(taskListingId).orElse(null);
        if (task == null) {
            r.setStatus("rejected");
            requestRepository.save(r);
            return Optional.of("Объявление больше не существует");
        }
        String st = task.getListingStatus() != null ? task.getListingStatus() : "open";
        if ("archived".equals(st)) {
            r.setStatus("rejected");
            requestRepository.save(r);
            return Optional.of("Объявление снято с публикации");
        }
        if (listingTakenByOtherExecutor(taskListingId)) {
            r.setStatus("rejected");
            requestRepository.save(r);
            return Optional.of("Сделка уже создана другим исполнителем");
        }
        boolean choose = chatService.isChooseAssignmentModeDescription(task.getDescription());
        if (choose) {
            Optional<DealChat> chat =
                    chatService.getOrCreateChat(childId, null, taskListingId, childId);
            if (chat.isEmpty()) {
                return Optional.of("Не удалось создать чат с заказчиком");
            }
        } else {
            Optional<Deal> deal = dealsService.createDeal(childId, "task", taskListingId);
            if (deal.isEmpty()) {
                return Optional.of("Не удалось создать сделку — попробуйте позже");
            }
            chatService.getOrCreateChat(childId, null, taskListingId, childId);
        }
        r.setStatus("approved");
        requestRepository.save(r);
        notificationService.notifyChildExternalTaskResolved(childId, taskListingId, true);
        return Optional.empty();
    }

    @Transactional
    public Optional<String> reject(UUID parentId, UUID requestId) {
        ChildExternalTaskRequest r = requestRepository.findByIdAndParentId(requestId, parentId).orElse(null);
        if (r == null) {
            return Optional.of("Запрос не найден");
        }
        if (!"pending".equals(r.getStatus())) {
            return Optional.of("Запрос уже обработан");
        }
        r.setStatus("rejected");
        requestRepository.save(r);
        notificationService.notifyChildExternalTaskResolved(r.getChildId(), r.getTaskListingId(), false);
        return Optional.empty();
    }

    /** Режим «первый откликнувшийся»: объявление в active и есть неснятая сделка. */
    private boolean listingTakenByOtherExecutor(UUID taskListingId) {
        TaskListing t = taskListingRepository.findById(taskListingId).orElse(null);
        if (t == null) {
            return true;
        }
        String st = t.getListingStatus() != null ? t.getListingStatus() : "open";
        if (!"active".equals(st)) {
            return false;
        }
        return dealRepository.findByTaskListingId(taskListingId).stream()
                .anyMatch(d -> {
                    String s = d.getStatus() != null ? d.getStatus() : "";
                    return !"cancelled".equals(s);
                });
    }

    private boolean childAlreadyInDeal(UUID taskListingId, UUID childId) {
        return dealRepository.findByTaskListingId(taskListingId).stream()
                .anyMatch(d -> childId.equals(d.getExecutorId())
                        && !"cancelled".equals(d.getStatus() != null ? d.getStatus() : ""));
    }

    private Map<String, Object> toMap(ChildExternalTaskRequest r) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", r.getId().toString());
        m.put("task_listing_id", r.getTaskListingId().toString());
        m.put("child_id", r.getChildId().toString());
        m.put("status", r.getStatus());
        m.put("created_at", r.getCreatedAt().toString());
        taskListingRepository.findById(r.getTaskListingId()).ifPresent(t -> {
            String line = t.getDescription() != null ? t.getDescription().split("\\R", 2)[0].trim() : "Задание";
            if (line.length() > 100) {
                line = line.substring(0, 97) + "...";
            }
            m.put("task_preview", line);
            m.put("reward_amount", t.getRewardAmount());
        });
        userRepository.findById(r.getChildId()).ifPresent(ch -> {
            String fn = ch.getFirstName() != null ? ch.getFirstName() : "";
            String ln = ch.getLastName() != null ? ch.getLastName() : "";
            String name = (fn + " " + ln).trim();
            m.put("child_display_name", name.isEmpty() ? "Ребёнок" : name);
        });
        return m;
    }
}
