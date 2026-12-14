package com.solvehelp.platform.service;

import com.solvehelp.platform.config.AdminProperties;
import com.solvehelp.platform.domain.StaffAccount;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.StaffAccountRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.security.StaffPermissions;
import com.solvehelp.platform.security.StaffRoles;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Доступ к выгрузке досье: только владелец ИП (bootstrap) / allowlist UUID + опциональный X-Dossier-Key.
 */
@Service
@RequiredArgsConstructor
public class DossierAccessService {

    private final AdminProperties adminProperties;
    private final AdminBootstrapService adminBootstrapService;
    private final UserRepository userRepository;
    private final StaffAccountRepository staffAccountRepository;

    public void assertCanExport(UUID adminId, String dossierKeyHeader) {
        if (adminId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Требуется авторизация");
        }
        StaffAccount staff = staffAccountRepository.findById(adminId).orElse(null);
        if (staff != null) {
            if (!staff.isActive()
                    || !StaffPermissions.has(staff.getRole(), StaffPermissions.Permission.USERS_DOSSIER)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Нет доступа");
            }
            if (adminProperties.isDossierOwnerOnly()
                    && !StaffRoles.OWNER.equals(staff.getRole())
                    && !parseAllowlist(adminProperties.getDossierExportAdminIds()).contains(staff.getId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Выгрузка досье доступна только владельцу платформы");
            }
        } else {
            User admin = userRepository.findById(adminId).orElse(null);
            if (admin == null || !"ADMIN".equals(admin.getRole())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Нет доступа");
            }
            if (adminProperties.isDossierOwnerOnly() && !isAllowedExporter(admin)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Выгрузка досье доступна только владельцу платформы");
            }
        }

        String requiredKey = adminProperties.getDossierExportKey();
        if (requiredKey != null && !requiredKey.isBlank()) {
            if (dossierKeyHeader == null || dossierKeyHeader.isBlank()
                    || !constantTimeEquals(requiredKey.trim(), dossierKeyHeader.trim())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Неверный или отсутствует ключ выгрузки досье (X-Dossier-Key)");
            }
        }
    }

    private boolean isAllowedExporter(User admin) {
        if (adminBootstrapService.isPlatformOwner(admin)) {
            return true;
        }
        Set<UUID> allow = parseAllowlist(adminProperties.getDossierExportAdminIds());
        return allow.contains(admin.getId());
    }

    private static Set<UUID> parseAllowlist(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(raw.split("[,;\\s]+"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> {
                    try {
                        return UUID.fromString(s);
                    } catch (IllegalArgumentException e) {
                        return null;
                    }
                })
                .filter(id -> id != null)
                .collect(Collectors.toSet());
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(sha256(a), sha256(b));
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return s.getBytes(StandardCharsets.UTF_8);
        }
    }
}
