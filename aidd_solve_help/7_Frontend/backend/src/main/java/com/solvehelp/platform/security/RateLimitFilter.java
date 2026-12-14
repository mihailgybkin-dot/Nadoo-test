package com.solvehelp.platform.security;

import com.solvehelp.platform.service.SecurityEventService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ограничение частоты для /auth/*, /upload и webhook платежей.
 * Для confirm/password/pin — более жёсткий лимит (антибрут).
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Set<String> STRICT_AUTH_PATHS = Set.of(
            "/auth/login-password",
            "/auth/login-pin",
            "/auth/login-confirm",
            "/auth/login-email-confirm",
            "/auth/register-confirm",
            "/auth/register-email-confirm",
            "/auth/forgot-password-confirm",
            "/staff/auth/login",
            "/staff/auth/set-password",
            "/staff/auth/change-password"
    );

    private static final class Window {
        volatile long windowStartMs;
        final AtomicInteger count = new AtomicInteger(0);
    }

    private final Map<String, Window> buckets = new ConcurrentHashMap<>();
    private final SecurityEventService securityEventService;

    @Value("${app.rate-limit.auth-per-minute:20}")
    private int authPerMinute;

    @Value("${app.rate-limit.auth-strict-per-minute:10}")
    private int authStrictPerMinute;

    @Value("${app.rate-limit.upload-per-minute:20}")
    private int uploadPerMinute;

    @Value("${app.rate-limit.webhook-per-minute:120}")
    private int webhookPerMinute;

    @Value("${app.rate-limit.client-errors-per-minute:10}")
    private int clientErrorsPerMinute;

    public RateLimitFilter(SecurityEventService securityEventService) {
        this.securityEventService = securityEventService;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && path.startsWith(ctx)) {
            path = path.substring(ctx.length());
        }
        int limit = 0;
        String bucketKey = null;
        if (STRICT_AUTH_PATHS.contains(path) && "POST".equalsIgnoreCase(request.getMethod())) {
            limit = authStrictPerMinute;
            bucketKey = "auth-strict:" + clientKey(request);
        } else if (path.startsWith("/auth/")
                || (path.startsWith("/staff/auth/") && "POST".equalsIgnoreCase(request.getMethod()))) {
            limit = authPerMinute;
            bucketKey = "auth:" + clientKey(request);
        } else if ("/upload".equals(path) && "POST".equalsIgnoreCase(request.getMethod())) {
            limit = uploadPerMinute;
            bucketKey = "upload:" + clientKey(request);
        } else if (path.startsWith("/payments/yookassa-webhook")
                || path.startsWith("/payments/paygine-escrow-webhook")
                || path.startsWith("/payments/modulbank-escrow-webhook")) {
            limit = webhookPerMinute;
            bucketKey = "webhook:" + clientKey(request);
        } else if ("/client-errors".equals(path) && "POST".equalsIgnoreCase(request.getMethod())) {
            limit = clientErrorsPerMinute;
            bucketKey = "client-errors:" + clientKey(request);
        }
        if (bucketKey != null && !allow(bucketKey, limit)) {
            try {
                securityEventService.reportRateLimit(
                        path,
                        clientKey(request),
                        request.getHeader("User-Agent"),
                        bucketKey);
            } catch (Exception ignored) {
                /* never block response on telemetry */
            }
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"rate_limit_exceeded\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }

    private boolean allow(String key, int limit) {
        long now = System.currentTimeMillis();
        Window w = buckets.computeIfAbsent(key, k -> {
            Window n = new Window();
            n.windowStartMs = now;
            return n;
        });
        synchronized (w) {
            if (now - w.windowStartMs >= 60_000) {
                w.windowStartMs = now;
                w.count.set(0);
            }
            return w.count.incrementAndGet() <= limit;
        }
    }

    public static String clientKey(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }
}
