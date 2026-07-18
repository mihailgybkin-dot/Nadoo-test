package com.solvehelp.platform.payment.sber;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.solvehelp.platform.config.EscrowPaymentProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * HTTP-клиент Sber API «Безопасные сделки».
 * POST: minified content + detached BASE64 signature (signing-rules).
 * Последовательность операций по одному beneficiary (lock) — иначе 429.
 */
@Slf4j
@Component
public class SberApiHttpClient {

    private final EscrowPaymentProperties properties;
    private final SberOAuthTokenService tokenService;
    private final SberContentSigner contentSigner;
    private final ObjectMapper objectMapper;
    private final RestClient.Builder restClientBuilder;

    public SberApiHttpClient(
            EscrowPaymentProperties properties,
            SberOAuthTokenService tokenService,
            SberContentSigner contentSigner,
            ObjectMapper objectMapper,
            @Qualifier("sberRestClientBuilder") RestClient.Builder restClientBuilder) {
        this.properties = properties;
        this.tokenService = tokenService;
        this.contentSigner = contentSigner;
        this.objectMapper = objectMapper;
        this.restClientBuilder = restClientBuilder;
    }

    private final ConcurrentHashMap<String, ReentrantLock> beneficiaryLocks = new ConcurrentHashMap<>();

    public JsonNode get(String path, Map<String, String> query) {
        return exchange("GET", path, null, query, null);
    }

    public JsonNode postSigned(String path, ObjectNode content, String beneficiaryLockKey) {
        return withBeneficiaryLock(beneficiaryLockKey, () -> {
            // Подписываем и кладём в body ОДИН И ТОТ ЖЕ minified JSON (иначе Сбер
            // проверяет signature против сериализованного content и падает на Verify sign).
            String minified = minify(content);
            String signature = contentSigner.signDetachedBase64(minified);
            ObjectNode body = objectMapper.createObjectNode();
            try {
                body.set("content", objectMapper.readTree(minified));
            } catch (Exception e) {
                throw new IllegalArgumentException("Cannot parse minified content", e);
            }
            body.put("signature", signature);
            return exchange("POST", path, body, null, minified);
        });
    }

    public JsonNode postSignedRaw(String path, String minifiedContent, String beneficiaryLockKey) {
        return withBeneficiaryLock(beneficiaryLockKey, () -> {
            String signature = contentSigner.signDetachedBase64(minifiedContent);
            ObjectNode body = objectMapper.createObjectNode();
            try {
                body.set("content", objectMapper.readTree(minifiedContent));
            } catch (Exception e) {
                throw new IllegalArgumentException("content is not valid JSON", e);
            }
            body.put("signature", signature);
            return exchange("POST", path, body, null, minifiedContent);
        });
    }

    private JsonNode withBeneficiaryLock(String key, java.util.concurrent.Callable<JsonNode> action) {
        if (key == null || key.isBlank()) {
            try {
                return action.call();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        ReentrantLock lock = beneficiaryLocks.computeIfAbsent(key, k -> new ReentrantLock());
        boolean locked;
        try {
            locked = lock.tryLock(120, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted waiting for beneficiary lock", e);
        }
        if (!locked) {
            throw new IllegalStateException("Timeout waiting for Sber beneficiary lock: " + key);
        }
        try {
            return action.call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            lock.unlock();
        }
    }

    private JsonNode exchange(String method, String path, ObjectNode body,
                              Map<String, String> query, String signedContentForRetry) {
        String url = buildUrl(path, query);
        int attempts = 0;
        while (true) {
            attempts++;
            // Сбер требует уникальный RqUID на каждую попытку (иначе 400 not unique).
            String rqUid = UUID.randomUUID().toString();
            try {
                String token = tokenService.getAccessToken();
                RestClient client = restClientBuilder.build();
                var spec = "GET".equals(method)
                        ? client.get().uri(url)
                        : client.post().uri(url).contentType(MediaType.APPLICATION_JSON).body(body);

                String response = spec
                        .header("Authorization", "Bearer " + token)
                        .header("X-IBM-Client-Id", properties.sberClientId())
                        .header("X-Rq-Uid", rqUid)
                        .header("RqUID", rqUid.replace("-", ""))
                        .header("nominalAccountId", properties.sberNominalAccountId())
                        .accept(MediaType.APPLICATION_JSON)
                        .retrieve()
                        .body(String.class);

                log.info("Sber {} {} X-Rq-Uid={} ok", method, path, rqUid);
                if (response == null || response.isBlank()) {
                    return objectMapper.createObjectNode();
                }
                return objectMapper.readTree(response);
            } catch (RestClientResponseException e) {
                int code = e.getStatusCode().value();
                String errBody = e.getResponseBodyAsString();
                log.warn("Sber {} {} X-Rq-Uid={} status={} body={}",
                        method, path, rqUid, code, truncate(errBody, 800));
                // 401 Verify sign / Check marketplace — это не протухший токен.
                boolean signOrMarketplace = errBody != null && (
                        errBody.contains("Verify sign")
                                || errBody.contains("Check marketplace")
                                || errBody.contains("sign stage"));
                if (code == 401 && attempts == 1 && !signOrMarketplace) {
                    tokenService.invalidate();
                    continue;
                }
                if (code == 429 && attempts < 4) {
                    sleep(500L * attempts);
                    continue;
                }
                if (code == 500 && signedContentForRetry != null && attempts < 3
                        && errBody != null && errBody.contains("SOWA")) {
                    // docs: re-sign content and retry
                    String signature = contentSigner.signDetachedBase64(signedContentForRetry);
                    if (body != null) {
                        body.put("signature", signature);
                    }
                    sleep(300L * attempts);
                    continue;
                }
                throw new IllegalStateException("Sber API error " + code + " X-Rq-Uid=" + rqUid
                        + ": " + truncate(errBody, 400), e);
            } catch (Exception e) {
                throw new IllegalStateException("Sber API call failed X-Rq-Uid=" + rqUid + ": " + e.getMessage(), e);
            }
        }
    }

    private String buildUrl(String path, Map<String, String> query) {
        String base = properties.sberApiUrl();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String prefix = properties.sberApiPrefix();
        if (!prefix.startsWith("/")) {
            prefix = "/" + prefix;
        }
        if (prefix.endsWith("/")) {
            prefix = prefix.substring(0, prefix.length() - 1);
        }
        String p = path.startsWith("/") ? path : "/" + path;
        StringBuilder sb = new StringBuilder(base).append(prefix).append(p);
        if (query != null && !query.isEmpty()) {
            sb.append('?');
            boolean first = true;
            for (Map.Entry<String, String> e : query.entrySet()) {
                if (!first) sb.append('&');
                first = false;
                sb.append(e.getKey()).append('=').append(java.net.URLEncoder.encode(
                        e.getValue() == null ? "" : e.getValue(), java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        return sb.toString();
    }

    public String minify(ObjectNode content) {
        try {
            // compact JSON without whitespace
            return objectMapper.writeValueAsString(content);
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot serialize content", e);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
