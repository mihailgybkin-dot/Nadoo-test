package com.solvehelp.platform.service;

import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class UserPresenceService {

    /** Пользователь считается онлайн, если был активен за этот интервал. */
    public static final Duration ONLINE_WINDOW = Duration.ofMinutes(5);

    /** Не писать last_seen_at чаще, чем раз в минуту. */
    private static final Duration TOUCH_THROTTLE = Duration.ofMinutes(1);

    private final UserRepository userRepository;
    private final Map<UUID, Long> lastTouchEpochMs = new ConcurrentHashMap<>();

    public void touch(UUID userId) {
        if (userId == null) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        Long prev = lastTouchEpochMs.get(userId);
        if (prev != null && nowMs - prev < TOUCH_THROTTLE.toMillis()) {
            return;
        }
        lastTouchEpochMs.put(userId, nowMs);
        Instant now = Instant.ofEpochMilli(nowMs);
        Instant threshold = now.minus(TOUCH_THROTTLE);
        try {
            userRepository.touchLastSeenIfStale(userId, now, threshold);
        } catch (Exception ignored) {
            // presence must not break API requests
        }
    }

    public static boolean isOnline(Instant lastSeenAt) {
        if (lastSeenAt == null) {
            return false;
        }
        return lastSeenAt.isAfter(Instant.now().minus(ONLINE_WINDOW));
    }

    public long countOnline() {
        return userRepository.countByLastSeenAtGreaterThanEqual(Instant.now().minus(ONLINE_WINDOW));
    }
}
