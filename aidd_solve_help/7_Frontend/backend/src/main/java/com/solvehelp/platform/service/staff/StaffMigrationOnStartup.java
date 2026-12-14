package com.solvehelp.platform.service.staff;

import com.solvehelp.platform.config.AdminProperties;
import com.solvehelp.platform.domain.StaffAccount;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.StaffAccountRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.security.StaffRoles;
import com.solvehelp.platform.service.AdminAuditService;
import com.solvehelp.platform.service.AdminBootstrapService;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Перенос текущих админов в сотрудники при старте (идемпотентно):
 * владелец (bootstrap email/телефон) → OWNER, users.role=ADMIN → ADMIN, users.role=CEO → CEO.
 * Хеш пароля пользователя копируется, чтобы владелец не приглашал сам себя.
 * Если staff с таким email уже есть — пропуск. Пользовательский аккаунт не меняется.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StaffMigrationOnStartup {

    private final StaffAccountRepository staffAccountRepository;
    private final UserRepository userRepository;
    private final AdminBootstrapService adminBootstrapService;
    private final AdminProperties adminProperties;
    private final StaffInviteService staffInviteService;
    private final AdminAuditService adminAuditService;
    private final PlatformTransactionManager transactionManager;

    @EventListener(ApplicationReadyEvent.class)
    @Order(Ordered.LOWEST_PRECEDENCE)
    public void migrateOnStartup() {
        try {
            int created = migrate();
            if (created > 0) {
                log.info("Staff migration: created {} staff account(s)", created);
            }
        } catch (Exception e) {
            log.error("Staff migration failed: {}", e.getMessage(), e);
        }
    }

    public int migrate() {
        int created = 0;
        UUID ownerStaffId = staffAccountRepository.findAll().stream()
                .filter(s -> StaffRoles.OWNER.equals(s.getRole()))
                .map(StaffAccount::getId)
                .findFirst()
                .orElse(null);

        if (ownerStaffId == null) {
            ownerStaffId = createOwner();
            if (ownerStaffId != null) {
                created++;
            }
        }

        for (User u : userRepository.findByRole("ADMIN")) {
            if (adminBootstrapService.isPlatformOwner(u)) {
                continue;
            }
            if (migrateUser(u, StaffRoles.ADMIN, ownerStaffId)) {
                created++;
            }
        }
        for (User u : userRepository.findByRole("CEO")) {
            if (migrateUser(u, StaffRoles.CEO, ownerStaffId)) {
                created++;
            }
        }
        return created;
    }

    private UUID createOwner() {
        User ownerUser = findOwnerUser();
        String email = ownerUser != null && hasText(ownerUser.getEmail())
                ? StaffViews.normalizeEmail(ownerUser.getEmail())
                : firstBootstrapEmail();
        if (email == null) {
            log.warn("Staff migration: owner not created — no bootstrap email and no owner user with email");
            return null;
        }
        if (staffAccountRepository.existsByEmail(email)) {
            log.warn("Staff migration: staff {} already exists, owner not created automatically",
                    StaffViews.maskEmail(email));
            return null;
        }
        try {
            return new TransactionTemplate(transactionManager).execute(tx -> {
                Instant now = Instant.now();
                String hash = ownerUser != null && hasText(ownerUser.getPasswordHash())
                        ? ownerUser.getPasswordHash() : null;
                StaffAccount.StaffAccountBuilder b = StaffAccount.builder()
                        .email(email)
                        .displayName(displayName(ownerUser, email))
                        .role(StaffRoles.OWNER)
                        .invitedAt(now);
                StaffAccount owner;
                if (hash != null) {
                    owner = staffAccountRepository.save(b
                            .status(StaffAccount.STATUS_ACTIVE)
                            .passwordHash(hash)
                            .passwordChangedAt(now)
                            .mustChangePassword(false)
                            .build());
                } else {
                    // Пароля в пользовательском аккаунте нет — владелец получает письмо с одноразовым паролем.
                    owner = staffAccountRepository.save(b
                            .status(StaffAccount.STATUS_INVITED)
                            .mustChangePassword(true)
                            .build());
                    staffInviteService.issueInviteAndSend(null, owner, "staff_migrated_invite", null);
                }
                logMigrated(owner, owner.getId(), ownerUser, hash != null);
                return owner.getId();
            });
        } catch (Exception e) {
            log.error("Staff migration: owner creation failed: {}", e.getMessage());
            return null;
        }
    }

    private boolean migrateUser(User u, String role, UUID ownerStaffId) {
        if (!hasText(u.getEmail())) {
            return false;
        }
        String email = StaffViews.normalizeEmail(u.getEmail());
        if (staffAccountRepository.existsByEmail(email)) {
            return false;
        }
        try {
            Boolean ok = new TransactionTemplate(transactionManager).execute(tx -> {
                Instant now = Instant.now();
                boolean hasHash = hasText(u.getPasswordHash());
                StaffAccount s = staffAccountRepository.save(StaffAccount.builder()
                        .email(email)
                        .displayName(displayName(u, email))
                        .role(role)
                        // Без пароля войти нельзя — показываем «Приглашение истекло», владелец отправит приглашение.
                        .status(hasHash ? StaffAccount.STATUS_ACTIVE : StaffAccount.STATUS_INVITE_EXPIRED)
                        .passwordHash(hasHash ? u.getPasswordHash() : null)
                        .passwordChangedAt(hasHash ? now : null)
                        .mustChangePassword(!hasHash)
                        .invitedByStaffId(ownerStaffId)
                        .invitedAt(now)
                        .build());
                logMigrated(s, ownerStaffId != null ? ownerStaffId : s.getId(), u, hasHash);
                return true;
            });
            return Boolean.TRUE.equals(ok);
        } catch (Exception e) {
            log.error("Staff migration: failed for {} ({}): {}", StaffViews.maskEmail(email), role, e.getMessage());
            return false;
        }
    }

    private void logMigrated(StaffAccount s, UUID actorId, User source, boolean passwordCopied) {
        log.info("Staff migration: {} → {} ({})", StaffViews.maskEmail(s.getEmail()), s.getRole(), s.getStatus());
        adminAuditService.log(actorId, "staff_migrated", null,
                source != null ? source.getId() : null, null,
                "Перенос из пользовательской роли в сотрудники",
                "{\"target_staff_id\":\"" + s.getId() + "\",\"role\":\"" + s.getRole()
                        + "\",\"status\":\"" + s.getStatus() + "\",\"password_copied\":" + passwordCopied + "}");
    }

    private User findOwnerUser() {
        for (String raw : adminProperties.getBootstrapEmails()) {
            if (!hasText(raw)) {
                continue;
            }
            Optional<User> u = userRepository.findByEmail(raw.trim());
            if (u.isEmpty()) {
                u = userRepository.findByEmail(StaffViews.normalizeEmail(raw));
            }
            if (u.isPresent()) {
                return u.get();
            }
        }
        return userRepository.findByRole("ADMIN").stream()
                .filter(adminBootstrapService::isPlatformOwner)
                .filter(u -> hasText(u.getEmail()))
                .findFirst()
                .orElse(null);
    }

    private String firstBootstrapEmail() {
        return adminProperties.getBootstrapEmails().stream()
                .filter(StaffMigrationOnStartup::hasText)
                .map(StaffViews::normalizeEmail)
                .findFirst()
                .orElse(null);
    }

    private static String displayName(User u, String email) {
        String name = u != null ? UserDisplayName.from(u) : null;
        if (!hasText(name)) {
            int at = email.indexOf('@');
            name = at > 0 ? email.substring(0, at) : email;
        }
        name = name.trim();
        return name.length() > 120 ? name.substring(0, 120) : name;
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}
