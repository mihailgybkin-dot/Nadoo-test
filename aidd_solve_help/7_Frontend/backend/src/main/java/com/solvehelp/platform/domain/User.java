package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(unique = true, length = 20)
    private String phone;

    @Column(name = "first_name", length = 100)
    private String firstName;

    @Column(name = "last_name", length = 100)
    private String lastName;

    @Column(name = "middle_name", length = 100)
    private String middleName;

    /** Публичный ник (чаты, карточки). Паспортные ФИО — first/last/middle. */
    @Column(name = "nickname", length = 80)
    private String nickname;

    @Column(unique = true, length = 255)
    private String email;

    /** BCrypt-хеш пароля для входа по email (nullable — старые аккаунты / VK). */
    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    /** BCrypt-хеш 4-значного PIN для быстрого входа (опционально). */
    @Column(name = "pin_hash", length = 255)
    private String pinHash;

    /** ID пользователя в VK ID (oauth). */
    @Column(name = "vk_user_id", length = 64, unique = true)
    private String vkUserId;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(name = "parent_id")
    private UUID parentId;

    @Column(name = "verification_status", nullable = false, length = 20)
    @Builder.Default
    private String verificationStatus = "not_verified";

    @Column(name = "registered_at", nullable = false)
    private Instant registeredAt;

    /** Последняя активность в приложении (обновляется при запросах с JWT). */
    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    @Column(length = 20)
    @Builder.Default
    private String role = "USER";

    /** Демо-баланс (руб.), далее — интеграция с банком */
    @Column(name = "balance_rub", nullable = false, precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal balanceRub = BigDecimal.ZERO;

    /** Демо: средства, замороженные под активные задания (эскроу до оплаты исполнителю или отмены объявления). */
    @Column(name = "frozen_balance_rub", nullable = false, precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal frozenBalanceRub = BigDecimal.ZERO;

    /** Средний рейтинг по отзывам после сделок (обновляется при новом отзыве). */
    @Column(name = "rating_avg", precision = 4, scale = 2)
    private BigDecimal ratingAvg;

    @Column(name = "rating_count", nullable = false)
    @Builder.Default
    private Integer ratingCount = 0;

    /** Пол для персонажа ребёнка: {@code female} / {@code male}. */
    @Column(length = 10)
    private String gender;

    /** Выбранный персонаж: {@code fox}, {@code bunny}, {@code crocodile}, {@code bear}. */
    @Column(name = "child_mascot", length = 20)
    private String childMascot;

    /** Игровая валюта «надлики» (семейные задания, Надо маркет). */
    @Column(name = "nadlik_balance", nullable = false)
    @Builder.Default
    private Integer nadlikBalance = 0;

    /** Детский ID для привязки без телефона (формат ND-XXXXXX). */
    @Column(name = "child_public_id", length = 12, unique = true)
    private String childPublicId;

    /** Предпочитаемая монетка: nadlik, nadocoin, nador. */
    @Column(name = "preferred_coin", length = 20)
    private String preferredCoin;

    /** Ребёнок запросил привязку карты — ждёт согласия родителя. */
    @Column(name = "child_card_link_requested", nullable = false)
    @Builder.Default
    private boolean childCardLinkRequested = false;

    /** Родитель разрешил привязку детской карты. */
    @Column(name = "child_card_parent_approved", nullable = false)
    @Builder.Default
    private boolean childCardParentApproved = false;

    /** Тип выплаты ребёнка, заданный родителем: card | sbp. */
    @Column(name = "child_payout_type", length = 16)
    private String childPayoutType;

    /** Реквизит выплаты ребёнка (номер карты или телефон СБП), только от родителя. */
    @Column(name = "child_payout_destination", length = 64)
    private String childPayoutDestination;

    /** Публичный URL аватара: обычно `/v1/uploads/…` после загрузки. */
    @Column(name = "avatar_url", columnDefinition = "text")
    private String avatarUrl;

    /** 1 — телефон, 2 — идентификация, 3 — активная подписка. */
    @Column(name = "verification_level", nullable = false)
    @Builder.Default
    private Integer verificationLevel = 1;

    @Column(name = "email_verified", nullable = false)
    @Builder.Default
    private boolean emailVerified = false;

    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

    @Column(name = "email_verify_code", length = 10)
    private String emailVerifyCode;

    @Column(name = "email_verify_expires_at")
    private Instant emailVerifyExpiresAt;

    @Column(name = "account_type", nullable = false, length = 20)
    @Builder.Default
    private String accountType = "individual";

    @Column(name = "pep_consent_at")
    private Instant pepConsentAt;

    /** Сохранённый способ оплаты ЮKassa (карта кошелька). */
    @Column(name = "wallet_payment_method_id", length = 64)
    private String walletPaymentMethodId;

    @Column(name = "wallet_card_last4", length = 4)
    private String walletCardLast4;

    @Column(name = "wallet_card_type", length = 32)
    private String walletCardType;

    @Column(name = "wallet_card_title", length = 64)
    private String walletCardTitle;

    /** active | suspended | deleted */
    @Column(name = "account_status", nullable = false, length = 20)
    @Builder.Default
    private String accountStatus = "active";

    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** Сколько раз исполнитель снялся или не выехал. На третьем — пауза приёма. */
    @Column(name = "task_drop_strikes", nullable = false)
    @Builder.Default
    private int taskDropStrikes = 0;

    @Column(name = "task_accept_blocked_until")
    private Instant taskAcceptBlockedUntil;

    @Column(name = "payout_paused", nullable = false)
    @Builder.Default
    private boolean payoutPaused = false;

    @Column(name = "payout_paused_until")
    private Instant payoutPausedUntil;

    @Column(name = "payout_pause_reason", length = 500)
    private String payoutPauseReason;

    public boolean isAccountActive() {
        return accountStatus == null || "active".equals(accountStatus);
    }

    /** Вывод заблокирован админом (спор / риск chargeback). */
    public boolean isPayoutCurrentlyPaused() {
        if (!payoutPaused) {
            return false;
        }
        if (payoutPausedUntil == null) {
            return true;
        }
        return Instant.now().isBefore(payoutPausedUntil);
    }

    @PrePersist
    public void prePersist() {
        if (registeredAt == null) {
            registeredAt = Instant.now();
        }
        if (verificationStatus == null) {
            verificationStatus = "not_verified";
        }
        if (role == null) {
            role = "USER";
        }
        if (balanceRub == null) {
            balanceRub = BigDecimal.ZERO;
        }
        if (frozenBalanceRub == null) {
            frozenBalanceRub = BigDecimal.ZERO;
        }
        if (ratingCount == null) {
            ratingCount = 0;
        }
        if (nadlikBalance == null) {
            nadlikBalance = 0;
        }
        if (verificationLevel == null) {
            verificationLevel = 1;
        }
        if (accountType == null) {
            accountType = "individual";
        }
        if (accountStatus == null) {
            accountStatus = "active";
        }
    }
}
