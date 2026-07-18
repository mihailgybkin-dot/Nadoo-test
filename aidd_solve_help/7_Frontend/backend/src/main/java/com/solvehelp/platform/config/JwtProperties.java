package com.solvehelp.platform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.jwt")
public class JwtProperties {

    /** HMAC secret; в prod обязателен (см. JwtStartupValidator). */
    private String secret = "";
    /** TTL access-токена (мс). По умолчанию 15 минут. */
    private long expirationMs = 900_000;
    /** TTL refresh-токена (мс). По умолчанию 365 дней — «оставаться в кабинете». */
    private long refreshExpirationMs = 31_536_000_000L;

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public long getExpirationMs() {
        return expirationMs;
    }

    public void setExpirationMs(long expirationMs) {
        this.expirationMs = expirationMs;
    }

    public long getRefreshExpirationMs() {
        return refreshExpirationMs;
    }

    public void setRefreshExpirationMs(long refreshExpirationMs) {
        this.refreshExpirationMs = refreshExpirationMs;
    }
}
