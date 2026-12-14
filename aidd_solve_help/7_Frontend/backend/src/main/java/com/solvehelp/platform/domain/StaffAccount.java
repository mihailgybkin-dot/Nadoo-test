package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

/** Сотрудник админ-панели. Вход отдельный от пользователей приложения (таблица users не используется). */
@Entity
@Table(name = "staff_accounts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StaffAccount {

    public static final String STATUS_INVITED = "INVITED";
    public static final String STATUS_EMAIL_FAILED = "EMAIL_FAILED";
    public static final String STATUS_INVITE_EXPIRED = "INVITE_EXPIRED";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DISABLED = "DISABLED";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** Всегда в нижнем регистре. */
    @Column(nullable = false, unique = true, length = 255)
    private String email;

    @Column(name = "display_name", nullable = false, length = 120)
    private String displayName;

    /** OWNER | TECH_COFOUNDER | ADMIN | MODERATOR | SUPPORT | CEO */
    @Column(nullable = false, length = 32)
    private String role;

    /** INVITED | EMAIL_FAILED | INVITE_EXPIRED | ACTIVE | DISABLED */
    @Column(nullable = false, length = 32)
    private String status;

    /** BCrypt-хеш постоянного пароля. */
    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    /** BCrypt-хеш одноразового пароля из письма. Открытый текст не хранится. */
    @Column(name = "invite_password_hash", length = 255)
    private String invitePasswordHash;

    @Column(name = "invite_expires_at")
    private Instant inviteExpiresAt;

    @Column(name = "must_change_password", nullable = false)
    @Builder.Default
    private boolean mustChangePassword = true;

    @Column(name = "password_changed_at")
    private Instant passwordChangedAt;

    @Column(name = "invited_by_staff_id")
    private UUID invitedByStaffId;

    @Column(name = "invited_at")
    private Instant invitedAt;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "disabled_at")
    private Instant disabledAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "failed_login_count", nullable = false)
    @Builder.Default
    private int failedLoginCount = 0;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @PrePersist
    public void prePersist() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = Instant.now();
    }

    public boolean isDisabled() {
        return STATUS_DISABLED.equals(status);
    }

    public boolean isActive() {
        return STATUS_ACTIVE.equals(status);
    }

    public boolean isLocked(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    public boolean isInviteValid(Instant now) {
        return invitePasswordHash != null && inviteExpiresAt != null && inviteExpiresAt.isAfter(now);
    }
}
