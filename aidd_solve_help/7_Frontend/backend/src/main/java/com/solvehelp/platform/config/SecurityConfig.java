package com.solvehelp.platform.config;

import com.solvehelp.platform.security.JwtAuthFilter;
import com.solvehelp.platform.security.RateLimitFilter;
import com.solvehelp.platform.security.StaffJwtAuthFilter;
import com.solvehelp.platform.security.StaffRoles;
import com.solvehelp.platform.service.SecurityEventService;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private static final String[] STAFF_ALL_ROLES = {
            StaffRoles.OWNER, StaffRoles.TECH_COFOUNDER, StaffRoles.ADMIN,
            StaffRoles.MODERATOR, StaffRoles.SUPPORT, StaffRoles.CEO};
    private static final String[] STAFF_ADMIN_PANEL_ROLES = {
            StaffRoles.OWNER, StaffRoles.TECH_COFOUNDER, StaffRoles.ADMIN,
            StaffRoles.MODERATOR, StaffRoles.SUPPORT};
    private static final String[] STAFF_MANAGER_ROLES = {StaffRoles.OWNER, StaffRoles.TECH_COFOUNDER};

    private final JwtAuthFilter jwtAuthFilter;
    private final StaffJwtAuthFilter staffJwtAuthFilter;
    private final RateLimitFilter rateLimitFilter;
    private final SecurityEventService securityEventService;
    private final StaffProperties staffProperties;

    @Value("${app.cors.allowed-origins:http://localhost:5173,http://localhost:3000}")
    private String allowedOrigins;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        // Capacitor Android (androidScheme=https) → Origin: https://localhost
        List<String> patterns = new java.util.ArrayList<>(Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList());
        for (String nativeOrigin : List.of(
                "https://localhost",
                "http://localhost",
                "capacitor://localhost",
                "ionic://localhost")) {
            if (!patterns.contains(nativeOrigin)) {
                patterns.add(nativeOrigin);
            }
        }
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(patterns);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            maybeReportAdminProbe(request);
                            writeJsonError(response, HttpServletResponse.SC_UNAUTHORIZED,
                                    "unauthorized", "Требуется авторизация");
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
                            if (authentication == null || !authentication.isAuthenticated()
                                    || "anonymousUser".equals(authentication.getPrincipal())) {
                                maybeReportAdminProbe(request);
                                writeJsonError(response, HttpServletResponse.SC_UNAUTHORIZED,
                                        "unauthorized", "Требуется авторизация");
                            } else if (hasAuthority(authentication, StaffRoles.AUTHORITY_PASSWORD_CHANGE_REQUIRED)) {
                                writeJsonError(response, HttpServletResponse.SC_FORBIDDEN,
                                        "password_change_required", "Сначала задайте новый пароль");
                            } else {
                                maybeReportAdminProbe(request);
                                writeJsonError(response, HttpServletResponse.SC_FORBIDDEN,
                                        "forbidden", "Нет доступа");
                            }
                        }))
                .authorizeHttpRequests(auth -> auth
                        // Публичный каталог и карта
                        .requestMatchers(HttpMethod.GET, "/rental-listings", "/rental-listings/*").permitAll()
                        .requestMatchers(HttpMethod.GET, "/task-listings", "/task-listings/*").permitAll()
                        .requestMatchers(HttpMethod.POST, "/rental-listings/*/view", "/task-listings/*/view").permitAll()
                        .requestMatchers(HttpMethod.GET, "/geocode/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/legal/documents").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        // Prometheus/Grafana scrape (docker network); внешний доступ — через nginx/firewall
                        .requestMatchers(HttpMethod.GET, "/actuator/prometheus", "/actuator/metrics", "/actuator/info").permitAll()
                        // Регистрация и обновление токена
                        .requestMatchers(HttpMethod.POST,
                                "/auth/register-request", "/auth/register-confirm",
                                "/auth/login-request", "/auth/login-confirm",
                                "/auth/register-email-request", "/auth/register-email-confirm",
                                "/auth/login-email-request", "/auth/login-email-confirm",
                                "/auth/login-password", "/auth/login-pin",
                                "/auth/forgot-password-request", "/auth/forgot-password-confirm",
                                "/auth/refresh", "/auth/vk", "/auth/vk/exchange").permitAll()
                        .requestMatchers(HttpMethod.GET, "/auth/sber/callback").permitAll()
                        .requestMatchers(HttpMethod.GET, "/escrow/status").permitAll()
                        // Bootstrap signup Сбера — только ADMIN (не публичный)
                        .requestMatchers(HttpMethod.POST, "/escrow/sber/bootstrap-signup").hasRole("ADMIN")
                        // Webhook платежей (защита — IP/подпись в контроллере)
                        .requestMatchers(HttpMethod.POST, "/payments/yookassa-webhook").permitAll()
                        .requestMatchers(HttpMethod.POST, "/payments/modulbank-escrow-webhook").permitAll()
                        .requestMatchers(HttpMethod.POST, "/payments/paygine-escrow-webhook").permitAll()
                        // Клиентские ошибки UI (с JWT user_id опционален)
                        .requestMatchers(HttpMethod.POST, "/client-errors").permitAll()
                        // Рукопожатие игровой комнаты. Детский аккаунт проверяется первым сообщением auth.
                        .requestMatchers("/rooms", "/rooms/**").permitAll()
                        // Верификационные документы — только через API, не напрямую
                        .requestMatchers(HttpMethod.GET, "/uploads/verification/**").denyAll()
                        // Фото объявлений в <img> без JWT
                        .requestMatchers(HttpMethod.GET, "/uploads/**").permitAll()
                        // Вход сотрудников админки (отдельно от /auth пользователей)
                        .requestMatchers(HttpMethod.POST, "/staff/auth/login", "/staff/auth/refresh").permitAll()
                        .requestMatchers("/staff/auth/**").access(staffTokenOnly())
                        // Обзор — все роли сотрудников, включая CEO
                        .requestMatchers(HttpMethod.GET, "/admin/dashboard").access(staffWithAnyRole(STAFF_ALL_ROLES))
                        // Раздел «Сотрудники» — владелец и технический сооснователь
                        .requestMatchers("/admin/staff", "/admin/staff/**").access(staffWithAnyRole(STAFF_MANAGER_ROLES))
                        // Остальная админка — сотрудники кроме CEO; детальные права — @PreAuthorize + StaffPermissionService
                        .requestMatchers("/admin/**").access(staffWithAnyRole(STAFF_ADMIN_PANEL_ROLES))
                        // Всё остальное — только с JWT access-токеном
                        .anyRequest().authenticated()
                )
                .addFilterBefore(rateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(staffJwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /** Любой валидный staff-токен (в т.ч. до смены одноразового пароля). Пользовательский JWT не подходит. */
    private AuthorizationManager<RequestAuthorizationContext> staffTokenOnly() {
        return (authentication, context) -> new AuthorizationDecision(
                hasAuthority(authentication.get(), StaffRoles.AUTHORITY_STAFF));
    }

    /**
     * Staff-токен с одной из ролей. Пользовательский JWT (ADMIN/CEO) пускается только
     * при app.staff.allow-user-admin-tokens=true (аварийный режим).
     */
    private AuthorizationManager<RequestAuthorizationContext> staffWithAnyRole(String... roles) {
        return (authentication, context) -> {
            Authentication a = authentication.get();
            if (a == null || !a.isAuthenticated()) {
                return new AuthorizationDecision(false);
            }
            boolean staff = hasAuthority(a, StaffRoles.AUTHORITY_STAFF);
            if (!staff && !staffProperties.isAllowUserAdminTokens()) {
                return new AuthorizationDecision(false);
            }
            for (String role : roles) {
                if (hasAuthority(a, StaffRoles.authority(role))) {
                    return new AuthorizationDecision(true);
                }
            }
            return new AuthorizationDecision(false);
        };
    }

    private static boolean hasAuthority(Authentication authentication, String authority) {
        if (authentication == null) {
            return false;
        }
        for (GrantedAuthority g : authentication.getAuthorities()) {
            if (authority.equals(g.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    private void maybeReportAdminProbe(jakarta.servlet.http.HttpServletRequest request) {
        try {
            String path = request.getRequestURI();
            String ctx = request.getContextPath();
            if (ctx != null && !ctx.isEmpty() && path.startsWith(ctx)) {
                path = path.substring(ctx.length());
            }
            if (path == null || !path.startsWith("/admin")) {
                return;
            }
            // Админ-UI сам опрашивает бейджи; при протухшем JWT это не «взлом».
            if ("/admin/dashboard".equals(path) || path.endsWith("/open-count")) {
                return;
            }
            String auth = request.getHeader("Authorization");
            if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
                return;
            }
            securityEventService.reportAdminProbe(
                    path,
                    RateLimitFilter.clientKey(request),
                    request.getHeader("User-Agent"));
        } catch (Exception ignored) {
            /* ignore */
        }
    }

    private static void writeJsonError(HttpServletResponse response, int status, String error, String message)
            throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        String safeMessage = message.replace("\"", "\\\"");
        response.getWriter().write("{\"error\":\"" + error + "\",\"message\":\"" + safeMessage + "\"}");
    }
}
