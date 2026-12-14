package com.solvehelp.platform.security;

import com.solvehelp.platform.config.StaffProperties;
import com.solvehelp.platform.domain.StaffAccount;
import com.solvehelp.platform.domain.StaffSession;
import com.solvehelp.platform.repository.StaffAccountRepository;
import com.solvehelp.platform.repository.StaffSessionRepository;
import com.solvehelp.platform.service.staff.StaffPasswordPolicy;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Аутентификация сотрудника по staff-JWT. Роль и статус читаются из БД на каждом запросе,
 * поэтому смена роли и отключение действуют сразу, без перевыпуска токена.
 * Пользовательские токены пропускает дальше — их обрабатывает {@link JwtAuthFilter}.
 */
@Component
@RequiredArgsConstructor
public class StaffJwtAuthFilter extends OncePerRequestFilter {

    private static final Duration TOUCH_THROTTLE = Duration.ofMinutes(5);

    private final JwtUtil jwtUtil;
    private final StaffAccountRepository staffAccountRepository;
    private final StaffSessionRepository staffSessionRepository;
    private final StaffProperties staffProperties;

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        Authentication existing = SecurityContextHolder.getContext().getAuthentication();
        if (existing != null && existing.isAuthenticated() && !(existing instanceof AnonymousAuthenticationToken)) {
            filterChain.doFilter(request, response);
            return;
        }
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            try {
                authenticate(auth.substring(7));
            } catch (Exception ignored) {
                // не staff-токен или невалидный — контекст не трогаем
            }
        }
        filterChain.doFilter(request, response);
    }

    private void authenticate(String token) {
        JwtUtil.StaffClaims claims = jwtUtil.parseStaffAccessToken(token);
        Instant now = Instant.now();

        StaffSession session = staffSessionRepository.findById(claims.sessionId()).orElse(null);
        if (session == null || !session.isActive(now) || !claims.staffId().equals(session.getStaffId())) {
            return;
        }
        StaffAccount staff = staffAccountRepository.findById(claims.staffId()).orElse(null);
        if (staff == null || !StaffRoles.isValid(staff.getRole()) || !canHoldSession(staff)) {
            return;
        }

        boolean pending = !staff.isActive()
                || StaffPasswordPolicy.changeRequiredReason(staff, now, staffProperties.getPasswordMaxAgeDays()) != null;

        List<SimpleGrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority(StaffRoles.AUTHORITY_STAFF));
        if (pending) {
            authorities.add(new SimpleGrantedAuthority(StaffRoles.AUTHORITY_PASSWORD_CHANGE_REQUIRED));
        } else {
            authorities.add(new SimpleGrantedAuthority(StaffRoles.authority(staff.getRole())));
        }
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(staff.getId(), null, authorities);
        authentication.setDetails(new StaffAuthDetails(session.getId(), staff.getRole(), pending));
        SecurityContextHolder.getContext().setAuthentication(authentication);

        Duration idle = Duration.ofHours(staffProperties.getSessionIdleHours());
        Instant target = now.plus(idle);
        if (session.getExpiresAt().isBefore(target.minus(TOUCH_THROTTLE))) {
            staffSessionRepository.touch(session.getId(), target);
        }
    }

    /** Сессию держит активный сотрудник или приглашённый, вошедший по одноразовому паролю. */
    private static boolean canHoldSession(StaffAccount staff) {
        String st = staff.getStatus();
        return StaffAccount.STATUS_ACTIVE.equals(st)
                || StaffAccount.STATUS_INVITED.equals(st)
                || StaffAccount.STATUS_EMAIL_FAILED.equals(st);
    }
}
