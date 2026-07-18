package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.PushDeviceToken;
import com.solvehelp.platform.repository.PushDeviceTokenRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Хранение push-токенов устройств.
 * TODO(owner): подключить FCM/APNs — заполнить PUSH_FCM_SERVER_KEY / APNS credentials и реализовать send().
 */
@Service
@RequiredArgsConstructor
public class PushNotificationService {

    private final PushDeviceTokenRepository pushDeviceTokenRepository;

    @Transactional
    public void registerToken(UUID userId, String platform, String token) {
        if (userId == null || token == null || token.isBlank()) {
            return;
        }
        String plat = platform != null && !platform.isBlank() ? platform.trim().toLowerCase() : "unknown";
        String tok = token.trim();
        if (tok.length() > 512) {
            tok = tok.substring(0, 512);
        }
        PushDeviceToken row = pushDeviceTokenRepository.findByUserIdAndPlatformAndToken(userId, plat, tok)
                .orElse(PushDeviceToken.builder()
                        .userId(userId)
                        .platform(plat)
                        .token(tok)
                        .build());
        row.setUpdatedAt(Instant.now());
        pushDeviceTokenRepository.save(row);
    }

    @Transactional
    public void removeAllForUser(UUID userId) {
        if (userId != null) {
            pushDeviceTokenRepository.deleteByUserId(userId);
        }
    }
}
