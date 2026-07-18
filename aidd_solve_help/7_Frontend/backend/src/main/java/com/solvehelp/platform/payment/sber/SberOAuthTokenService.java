package com.solvehelp.platform.payment.sber;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.solvehelp.platform.config.EscrowPaymentProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * OAuth2 access/refresh для Sber API (СберБизнес).
 * Access token ~60 мин; refresh ~180 дней.
 * ВАЖНО: Сбер ротирует refresh_token при каждом обновлении — актуальная пара
 * сохраняется в БД (sber_oauth_token), иначе после рестарта контейнера
 * env-токены уже недействительны (invalid_grant / UNAUTHORIZED).
 * Документация: https://developers.sber.ru/docs/ru/sber-api/start/oauth
 */
@Slf4j
@Component
public class SberOAuthTokenService {

    private final EscrowPaymentProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient.Builder restClientBuilder;
    private final JdbcTemplate jdbcTemplate;

    private final AtomicReference<TokenState> state = new AtomicReference<>();
    private boolean persistedLoaded = false;

    public SberOAuthTokenService(
            EscrowPaymentProperties properties,
            ObjectMapper objectMapper,
            @Qualifier("sberRestClientBuilder") RestClient.Builder restClientBuilder,
            JdbcTemplate jdbcTemplate) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClientBuilder = restClientBuilder;
        this.jdbcTemplate = jdbcTemplate;
    }

    public synchronized String getAccessToken() {
        loadPersistedIfNeeded();
        TokenState current = state.get();
        if (current != null && current.accessToken != null
                && current.expiresAt != null
                && Instant.now().isBefore(current.expiresAt.minusSeconds(60))) {
            return current.accessToken;
        }
        if (current != null && current.refreshToken != null && !current.refreshToken.isBlank()) {
            try {
                return refresh(current.refreshToken);
            } catch (Exception e) {
                log.warn("Sber refresh_token failed, will try bootstrap token: {}", e.getMessage());
            }
        }
        String bootstrap = properties.sberAccessToken();
        if (bootstrap != null && !bootstrap.isBlank()) {
            String refresh = properties.sberRefreshToken();
            Instant exp = Instant.now().plusSeconds(properties.sberAccessTokenTtlSeconds());
            state.set(new TokenState(bootstrap, refresh, exp));
            // Не сохраняем в БД: цепочка фиксируется только после успешного refresh,
            // чтобы транзиентная ошибка не затёрла живой refresh_token.
            return bootstrap;
        }
        throw new IllegalStateException(
                "Sber access token unavailable. Set SBER_ACCESS_TOKEN (+ optional SBER_REFRESH_TOKEN) "
                        + "from СберБизнес / Sber API cabinet, or complete OAuth authorization code flow.");
    }

    public synchronized void invalidate() {
        TokenState current = state.get();
        if (current != null) {
            state.set(new TokenState(null, current.refreshToken, Instant.EPOCH));
        }
    }

    /**
     * Загружает сохранённую пару токенов из БД, если env-токены не менялись.
     * Если в env появился новый refresh_token (выпущена новая пара в кабинете) —
     * сохранённая цепочка сбрасывается и начинается с env-токенов.
     */
    private void loadPersistedIfNeeded() {
        if (persistedLoaded) {
            return;
        }
        persistedLoaded = true;
        try {
            var rows = jdbcTemplate.queryForList(
                    "SELECT access_token, refresh_token, expires_at, env_refresh_token FROM sber_oauth_token WHERE id = 1");
            if (rows.isEmpty()) {
                return;
            }
            var row = rows.get(0);
            String envRefresh = properties.sberRefreshToken();
            String storedEnvMarker = (String) row.get("env_refresh_token");
            if (envRefresh != null && !envRefresh.isBlank()
                    && storedEnvMarker != null && !envRefresh.equals(storedEnvMarker)) {
                log.info("Sber: env refresh_token changed — starting new token chain from env");
                return;
            }
            String access = (String) row.get("access_token");
            String refresh = (String) row.get("refresh_token");
            Object expObj = row.get("expires_at");
            Instant exp = expObj instanceof Timestamp ts ? ts.toInstant() : Instant.EPOCH;
            if (refresh != null && !refresh.isBlank()) {
                state.set(new TokenState(access, refresh, exp));
                log.info("Sber: loaded persisted token chain from DB (expires_at={})", exp);
            }
        } catch (Exception e) {
            log.warn("Sber: cannot load persisted tokens: {}", e.getMessage());
        }
    }

    private void persist(String accessToken, String refreshToken, Instant expiresAt) {
        try {
            String envMarker = properties.sberRefreshToken();
            int updated = jdbcTemplate.update(
                    "UPDATE sber_oauth_token SET access_token = ?, refresh_token = ?, expires_at = ?, env_refresh_token = ?, updated_at = ? WHERE id = 1",
                    accessToken, refreshToken, Timestamp.from(expiresAt), envMarker, Timestamp.from(Instant.now()));
            if (updated == 0) {
                jdbcTemplate.update(
                        "INSERT INTO sber_oauth_token (id, access_token, refresh_token, expires_at, env_refresh_token, updated_at) VALUES (1, ?, ?, ?, ?, ?)",
                        accessToken, refreshToken, Timestamp.from(expiresAt), envMarker, Timestamp.from(Instant.now()));
            }
        } catch (Exception e) {
            log.warn("Sber: cannot persist tokens: {}", e.getMessage());
        }
    }

    private String refresh(String refreshToken) {
        String tokenUrl = properties.sberTokenUrl();
        if (tokenUrl == null || tokenUrl.isBlank()) {
            throw new IllegalStateException("SBER_TOKEN_URL is empty");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", refreshToken);
        form.add("client_id", properties.sberClientId());
        form.add("client_secret", properties.sberClientSecret());
        if (properties.sberScope() != null && !properties.sberScope().isBlank()) {
            form.add("scope", properties.sberScope());
        }

        RestClient client = restClientBuilder.build();
        String body = client.post()
                .uri(tokenUrl)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .header("RqUID", java.util.UUID.randomUUID().toString().replace("-", ""))
                .body(form)
                .retrieve()
                .body(String.class);

        try {
            JsonNode json = objectMapper.readTree(body);
            String access = text(json, "access_token");
            String refresh = text(json, "refresh_token");
            if (refresh == null || refresh.isBlank()) {
                refresh = refreshToken;
            }
            long expiresIn = json.path("expires_in").asLong(3600);
            Instant exp = Instant.now().plusSeconds(Math.max(60, expiresIn));
            state.set(new TokenState(access, refresh, exp));
            persist(access, refresh, exp);
            log.info("Sber access_token refreshed, expires_in={}", expiresIn);
            return access;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse Sber token response: " + e.getMessage(), e);
        }
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private record TokenState(String accessToken, String refreshToken, Instant expiresAt) {}
}
