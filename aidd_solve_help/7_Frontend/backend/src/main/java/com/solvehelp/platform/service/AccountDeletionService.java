package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.AccountDeletionLog;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.AccountDeletionLogRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RefreshTokenRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.repository.WalletPayoutRequestRepository;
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
public class AccountDeletionService {

    private final UserRepository userRepository;
    private final DealRepository dealRepository;
    private final WalletPayoutRequestRepository walletPayoutRequestRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final AccountDeletionLogRepository accountDeletionLogRepository;
    private final PushNotificationService pushNotificationService;

    public record DeletionBlocker(String code, String message) {}

    public Optional<DeletionBlocker> validateDeletion(UUID userId) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null || !user.isAccountActive()) {
            return Optional.of(new DeletionBlocker("not_found", "Аккаунт не найден"));
        }
        if ("ADMIN".equalsIgnoreCase(user.getRole())) {
            return Optional.of(new DeletionBlocker("admin", "Администраторский аккаунт нельзя удалить через приложение"));
        }
        if (userRepository.existsByParentId(userId)) {
            return Optional.of(new DeletionBlocker("children_linked",
                    "Сначала отвяжите всех детей в семейном кабинете"));
        }
        if (dealRepository.countOpenDealsForUser(userId) > 0) {
            return Optional.of(new DeletionBlocker("open_deals",
                    "Есть незавершённые сделки. Завершите или отмените их перед удалением аккаунта"));
        }
        if (user.getFrozenBalanceRub() != null && user.getFrozenBalanceRub().compareTo(BigDecimal.ZERO) > 0) {
            return Optional.of(new DeletionBlocker("frozen_funds",
                    "На счёте есть зарезервированные средства. Дождитесь завершения сделок"));
        }
        if (user.getBalanceRub() != null && user.getBalanceRub().compareTo(BigDecimal.ZERO) > 0) {
            return Optional.of(new DeletionBlocker("balance",
                    "На кошельке остался баланс. Выведите средства перед удалением аккаунта"));
        }
        if (walletPayoutRequestRepository.existsByUserIdAndStatusIn(userId, List.of("pending", "processing"))) {
            return Optional.of(new DeletionBlocker("payout_pending",
                    "Есть заявка на вывод средств в обработке. Дождитесь её завершения"));
        }
        return Optional.empty();
    }

    @Transactional
    public Optional<DeletionBlocker> deleteAccount(UUID userId, String reason, String ip, String userAgent) {
        Optional<DeletionBlocker> blocker = validateDeletion(userId);
        if (blocker.isPresent()) {
            return blocker;
        }
        User user = userRepository.findById(userId).orElse(null);
        if (user == null) {
            return Optional.of(new DeletionBlocker("not_found", "Аккаунт не найден"));
        }

        Instant now = Instant.now();
        accountDeletionLogRepository.save(AccountDeletionLog.builder()
                .userId(userId)
                .requestedAt(now)
                .ipAddress(ip)
                .userAgent(userAgent)
                .reason(reason != null && !reason.isBlank() ? reason.trim() : null)
                .build());

        refreshTokenRepository.revokeAllForUser(userId, now);
        pushNotificationService.removeAllForUser(userId);
        anonymizeUser(user);
        userRepository.save(user);
        return Optional.empty();
    }

    private void anonymizeUser(User user) {
        Instant now = Instant.now();
        String tombstonePhone = tombstonePhone(user.getId());
        String tombstoneEmail = "deleted+" + user.getId() + "@deleted.nadoo";

        user.setPhone(tombstonePhone);
        user.setEmail(tombstoneEmail);
        user.setFirstName("Удалённый");
        user.setLastName(null);
        user.setDateOfBirth(null);
        user.setGender(null);
        user.setAvatarUrl(null);
        user.setChildPublicId(null);
        user.setEmailVerified(false);
        user.setEmailVerifiedAt(null);
        user.setEmailVerifyCode(null);
        user.setEmailVerifyExpiresAt(null);
        user.setParentId(null);
        user.setBalanceRub(BigDecimal.ZERO);
        user.setFrozenBalanceRub(BigDecimal.ZERO);
        user.setNadlikBalance(0);
        user.setChildCardLinkRequested(false);
        user.setChildCardParentApproved(false);
        user.setVerificationStatus("not_verified");
        user.setVerificationLevel(1);
        user.setAccountStatus("deleted");
        user.setDeletedAt(now);
    }

    /** Уникальный placeholder для phone (VARCHAR 20), освобождает реальный номер. */
    private static String tombstonePhone(UUID userId) {
        String hex = userId.toString().replace("-", "");
        return "D" + hex.substring(0, Math.min(19, hex.length()));
    }
}
