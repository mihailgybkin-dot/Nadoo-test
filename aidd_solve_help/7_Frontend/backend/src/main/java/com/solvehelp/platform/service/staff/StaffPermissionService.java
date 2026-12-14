package com.solvehelp.platform.service.staff;

import com.solvehelp.platform.security.StaffPermissions;
import com.solvehelp.platform.security.StaffPermissions.Permission;
import com.solvehelp.platform.security.StaffRoles;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

/**
 * Проверка прав текущего запроса по матрице {@link StaffPermissions}.
 * Используется в {@code @PreAuthorize("@staffPermissionService.has('...')")} и внутри сервисов.
 * Роль берётся из authorities, выставленных фильтром (для staff — из БД на каждом запросе).
 */
@Service("staffPermissionService")
public class StaffPermissionService {

    /** Роль админки текущего запроса (staff-роль или ADMIN/CEO из пользовательского токена). */
    public Optional<String> currentRole() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return Optional.empty();
        }
        String best = null;
        int bestRank = Integer.MAX_VALUE;
        for (GrantedAuthority a : auth.getAuthorities()) {
            String name = a.getAuthority();
            if (name == null || !name.startsWith("ROLE_")) {
                continue;
            }
            String role = name.substring(5);
            int rank = StaffRoles.ALL.indexOf(role);
            if (rank >= 0 && rank < bestRank) {
                best = role;
                bestRank = rank;
            }
        }
        return Optional.ofNullable(best);
    }

    public boolean isStaffRequest() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> StaffRoles.AUTHORITY_STAFF.equals(a.getAuthority()));
    }

    /** Для SpEL: {@code @staffPermissionService.has('DEALS_MANAGE')}. */
    public boolean has(String permission) {
        Permission p;
        try {
            p = Permission.valueOf(permission);
        } catch (IllegalArgumentException | NullPointerException e) {
            return false;
        }
        return has(p);
    }

    public boolean has(Permission permission) {
        return currentRole().map(r -> StaffPermissions.has(r, permission)).orElse(false);
    }

    public void require(Permission permission) {
        if (!has(permission)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Нет доступа");
        }
    }

    public boolean canRunInboxAction(String action) {
        return currentRole().map(r -> StaffPermissions.canRunInboxAction(r, action)).orElse(false);
    }
}
