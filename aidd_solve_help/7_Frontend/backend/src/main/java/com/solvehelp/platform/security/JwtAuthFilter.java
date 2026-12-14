package com.solvehelp.platform.security;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.service.UserPresenceService;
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
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;
    private final UserRepository userRepository;
    private final UserPresenceService userPresenceService;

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
            String token = auth.substring(7);
            try {
                // staff-токены отклоняются в parseToken (другой typ) — их обрабатывает StaffJwtAuthFilter
                JwtUtil.JwtClaims claims = jwtUtil.parseToken(token, JwtUtil.TYPE_ACCESS);
                Optional<User> userOpt = userRepository.findById(claims.userId());
                if (userOpt.isEmpty() || !userOpt.get().isAccountActive()) {
                    filterChain.doFilter(request, response);
                    return;
                }
                User user = userOpt.get();
                String roleName = user.getRole() != null ? user.getRole() : "USER";
                String role = "ROLE_" + roleName;
                List<SimpleGrantedAuthority> authorities = Stream.of(role)
                        .map(SimpleGrantedAuthority::new)
                        .toList();
                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(
                                claims.userId(),
                                null,
                                authorities);
                SecurityContextHolder.getContext().setAuthentication(authentication);
                userPresenceService.touch(claims.userId());
            } catch (Exception ignored) {
                // invalid token — leave context empty
            }
        }
        filterChain.doFilter(request, response);
    }
}
