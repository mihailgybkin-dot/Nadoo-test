package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.ChildTask;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.ChildTaskRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ChildTasksService {

    private final ChildTaskRepository childTaskRepository;
    private final UserRepository userRepository;
    private final WalletService walletService;
    private final NotificationService notificationService;
    private final PlatformFinanceProperties financeProperties;

    @Transactional
    public Optional<ChildTask> create(UUID parentId, String description, BigDecimal rewardAmount, UUID childId,
                                      String taskMediaJson) {
        if (userRepository.findById(parentId).isEmpty()) {
            return Optional.empty();
        }
        Optional<User> childOpt = userRepository.findById(childId);
        if (childOpt.isEmpty()) {
            return Optional.empty();
        }
        User child = childOpt.get();
        if (child.getParentId() == null || !child.getParentId().equals(parentId)) {
            return Optional.empty();
        }
        rewardAmount = rewardAmount != null ? rewardAmount.setScale(2, java.math.RoundingMode.HALF_UP) : BigDecimal.ZERO;
        if (rewardAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        ChildTask t = ChildTask.builder()
                .parentId(parentId)
                .childId(childId)
                .description(description)
                .rewardAmount(rewardAmount)
                .status("pending")
                .taskMediaJson(normalizeMediaJson(taskMediaJson))
                .build();
        t = childTaskRepository.save(t);
        if (!walletService.freezeTaskEscrow(parentId, rewardAmount, t.getId(), "Заморозка: семейное задание")) {
            childTaskRepository.delete(t);
            return Optional.empty();
        }
        String preview = description != null ? description : "";
        notificationService.notifyFamilyChildNewTask(childId, parentId, t.getId(), preview);
        return Optional.of(t);
    }

    public Optional<ChildTask> get(UUID id) {
        return childTaskRepository.findById(id);
    }

    @Transactional
    public boolean response(UUID id, UUID userId, String body, String voiceUrl, String responseMediaJson) {
        Optional<ChildTask> opt = childTaskRepository.findById(id)
                .filter(t -> t.getChildId().equals(userId))
                .filter(t -> "pending".equals(t.getStatus()));
        if (opt.isEmpty()) {
            return false;
        }
        ChildTask t = opt.get();
        if (!hasAnyChildResponse(body, voiceUrl, responseMediaJson)) {
            return false;
        }
        t.setResponseBody(body != null ? body : "");
        t.setResponseVoiceUrl(voiceUrl);
        t.setResponseMediaJson(normalizeMediaJson(responseMediaJson));
        childTaskRepository.save(t);
        notificationService.notifyFamilyParentTaskResponse(t.getParentId(), t.getId());
        return true;
    }

    @Transactional
    public boolean confirm(UUID id, UUID userId) {
        Optional<ChildTask> opt = childTaskRepository.findById(id)
                .filter(t -> t.getParentId().equals(userId));
        if (opt.isEmpty()) {
            return false;
        }
        ChildTask t = opt.get();
        if (!"pending".equals(t.getStatus())) {
            return false;
        }
        if (!childSubmittedEvidence(t)) {
            return false;
        }
        if (!walletService.settleChildTaskReward(t.getParentId(), t.getChildId(), t.getRewardAmount(), t.getId())) {
            return false;
        }
        t.setStatus("completed");
        t.setCompletedAt(Instant.now());
        childTaskRepository.save(t);
        BigDecimal gross = t.getRewardAmount().setScale(2, java.math.RoundingMode.HALF_UP);
        BigDecimal fee = financeProperties.commissionOf(gross);
        BigDecimal netToChild = gross.subtract(fee);
        notificationService.notifyFamilyChildTaskConfirmed(t.getChildId(), t.getId(), netToChild);
        return true;
    }

    @Transactional
    public boolean decline(UUID id, UUID userId) {
        Optional<ChildTask> opt = childTaskRepository.findById(id)
                .filter(t -> t.getChildId().equals(userId))
                .filter(t -> "pending".equals(t.getStatus()))
                .filter(t -> !childSubmittedEvidence(t));
        if (opt.isEmpty()) {
            return false;
        }
        ChildTask t = opt.get();
        if (!walletService.declineChildTaskAndRelease(t.getParentId(), t.getRewardAmount(), t.getId())) {
            return false;
        }
        t.setStatus("declined");
        t.setDeclinedAt(Instant.now());
        childTaskRepository.save(t);
        return true;
    }

    public List<ChildTask> listForUser(UUID userId) {
        return childTaskRepository.findByParentIdOrChildId(userId, userId);
    }

    private static String normalizeMediaJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        return "[]".equals(s) ? null : s;
    }

    private static boolean hasAnyChildResponse(String body, String voiceUrl, String mediaJson) {
        if (body != null && !body.trim().isEmpty()) {
            return true;
        }
        if (voiceUrl != null && !voiceUrl.isBlank()) {
            return true;
        }
        if (mediaJson == null || mediaJson.isBlank()) {
            return false;
        }
        String m = mediaJson.trim();
        return !"[]".equals(m);
    }

    private static boolean childSubmittedEvidence(ChildTask t) {
        if (t.getResponseBody() != null && !t.getResponseBody().trim().isEmpty()) {
            return true;
        }
        if (t.getResponseVoiceUrl() != null && !t.getResponseVoiceUrl().isBlank()) {
            return true;
        }
        String mj = t.getResponseMediaJson();
        return mj != null && !mj.isBlank() && !"[]".equals(mj.trim());
    }
}
