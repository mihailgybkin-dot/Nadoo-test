package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.PushDeviceToken;
import com.solvehelp.platform.repository.PushDeviceTokenRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Хранение push-токенов и отправка через RuStore.
 * Сервер шлёт только токены с платформой rustore.
 */
@Service
@RequiredArgsConstructor
public class PushNotificationService {

    private final PushDeviceTokenRepository pushDeviceTokenRepository;
    private final RustorePushClient rustorePushClient;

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

    public void send(UUID userId, String title, String body) {
        if (userId == null || !rustorePushClient.isConfigured()) {
            return;
        }
        for (PushDeviceToken row : pushDeviceTokenRepository.findByUserId(userId)) {
            if (row.getPlatform() != null && "rustore".equalsIgnoreCase(row.getPlatform())) {
                rustorePushClient.send(row.getToken(), title, body);
            }
        }
    }

    @Transactional
    public void removeAllForUser(UUID userId) {
        if (userId != null) {
            pushDeviceTokenRepository.deleteByUserId(userId);
        }
    }
}
