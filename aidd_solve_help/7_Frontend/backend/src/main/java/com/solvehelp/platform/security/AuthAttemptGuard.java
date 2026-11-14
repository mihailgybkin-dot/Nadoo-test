package com.solvehelp.platform.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Временная блокировка после серии неудачных попыток входа (пароль / PIN / код).
 */
@Service
public class AuthAttemptGuard {

    public enum FailureOutcome {
        RECORDED,
        LOCKED_NOW,
        ALREADY_LOCKED
    }

    private static final class State {
        int failures;
        long windowStartMs;
        long lockedUntilMs;
    }

    private final Map<String, State> states = new ConcurrentHashMap<>();

    @Value("${app.rate-limit.auth-lockout-max-failures:8}")
    private int maxFailures;

    @Value("${app.rate-limit.auth-lockout-minutes:30}")
    private int lockoutMinutes;

    @Value("${app.rate-limit.auth-lockout-window-minutes:15}")
    private int windowMinutes;

    public void checkNotLocked(String bucketKey) {
        State s = states.get(normalize(bucketKey));
        if (s == null) {
            return;
        }
        long now = System.currentTimeMillis();
        synchronized (s) {
            if (s.lockedUntilMs > now) {
                long mins = Math.max(1, (s.lockedUntilMs - now + 59_999) / 60_000);
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "Слишком много неудачных попыток. Повторите через " + mins + " мин.");
            }
        }
    }

    public boolean isLocked(String bucketKey) {
        State s = states.get(normalize(bucketKey));
        if (s == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        synchronized (s) {
            return s.lockedUntilMs > now;
        }
    }

    public FailureOutcome recordFailure(String bucketKey) {
        String key = normalize(bucketKey);
        long now = System.currentTimeMillis();
        long windowMs = windowMinutes * 60_000L;
        long lockMs = lockoutMinutes * 60_000L;
        State s = states.computeIfAbsent(key, k -> new State());
        synchronized (s) {
            if (s.lockedUntilMs > now) {
                return FailureOutcome.ALREADY_LOCKED;
            }
            if (now - s.windowStartMs > windowMs) {
                s.windowStartMs = now;
                s.failures = 0;
            }
            s.failures++;
            if (s.failures >= maxFailures) {
                s.lockedUntilMs = now + lockMs;
                s.failures = 0;
                s.windowStartMs = now;
                return FailureOutcome.LOCKED_NOW;
            }
            return FailureOutcome.RECORDED;
        }
    }

    public void recordSuccess(String bucketKey) {
        states.remove(normalize(bucketKey));
    }

    private static String normalize(String key) {
        return key == null ? "unknown" : key.trim().toLowerCase();
    }
}
