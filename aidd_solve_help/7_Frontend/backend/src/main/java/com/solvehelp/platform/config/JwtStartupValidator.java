package com.solvehelp.platform.config;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * В prod-профиле приложение не стартует без JWT_SECRET длиной ≥ 256 бит (32 байта в UTF-8).
 */
@Component
public class JwtStartupValidator {

    private static final int MIN_SECRET_BYTES = 32;

    private final JwtProperties jwtProperties;
    private final Environment environment;

    public JwtStartupValidator(JwtProperties jwtProperties, Environment environment) {
        this.jwtProperties = jwtProperties;
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void validate() {
        boolean prod = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        String secret = jwtProperties.getSecret();
        if (secret == null || secret.isBlank()) {
            if (prod) {
                throw new IllegalStateException(
                        "JWT_SECRET не задан. В production задайте переменную окружения JWT_SECRET (минимум 32 символа).");
            }
            return;
        }
        if (secret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            if (prod) {
                throw new IllegalStateException(
                        "JWT_SECRET слишком короткий: требуется минимум 256 бит (32 байта в UTF-8).");
            }
        }
        if (prod && secret.contains("defaultSecretKeyForDevelopmentOnly")) {
            throw new IllegalStateException("JWT_SECRET не может быть dev-значением по умолчанию в production.");
        }
    }
}
