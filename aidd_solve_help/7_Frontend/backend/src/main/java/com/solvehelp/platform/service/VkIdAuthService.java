package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class VkIdAuthService {

    private final UserRepository userRepository;
    private final RefreshTokenService refreshTokenService;
    private final AdminBootstrapService adminBootstrapService;
    private final ConsentService consentService;

    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${app.vkid.client-id:}")
    private String clientId;

    @Value("${app.vkid.service-token:}")
    private String serviceToken;

    /**
     * Обмен authorization code на access_token VK ID (серверный вызов — без fetch из браузера).
     * Все параметры — в form body (как в документации VK ID).
     */
    public Optional<String> exchangeAuthorizationCode(String code, String deviceId, String state,
                                                       String redirectUri, String codeVerifier) {
        if (code == null || code.isBlank() || deviceId == null || deviceId.isBlank()
                || clientId == null || clientId.isBlank()) {
            return Optional.empty();
        }
        if (codeVerifier == null || codeVerifier.isBlank()) {
            return Optional.empty();
        }
        String redirect = redirectUri != null && !redirectUri.isBlank() ? redirectUri.trim() : "https://app.nadoo.ru/";
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
            MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
            body.add("grant_type", "authorization_code");
            body.add("code", code.trim());
            body.add("code_verifier", codeVerifier.trim());
            body.add("redirect_uri", redirect);
            body.add("client_id", clientId.trim());
            body.add("device_id", deviceId.trim());
            body.add("state", state != null ? state : "");
            if (serviceToken != null && !serviceToken.isBlank()) {
                body.add("client_secret", serviceToken.trim());
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = restTemplate.postForObject(
                    "https://id.vk.ru/oauth2/auth",
                    new HttpEntity<>(body, headers),
                    Map.class);
            if (raw == null) {
                return Optional.empty();
            }
            if (raw.get("error") != null) {
                log.warn("VK ID token exchange error: {} — {}", raw.get("error"), raw.get("error_description"));
                return Optional.empty();
            }
            Object token = raw.get("access_token");
            if (token == null && raw.get("response") instanceof Map<?, ?> resp) {
                token = resp.get("access_token");
            }
            String access = asString(token);
            return access != null && !access.isBlank() ? Optional.of(access) : Optional.empty();
        } catch (RestClientException e) {
            log.warn("VK ID token exchange failed: {}", e.getMessage());
            throw new IllegalStateException("VK ID временно недоступен. Попробуйте позже.", e);
        }
    }

    @Transactional
    public Optional<AuthService.AuthResult> loginWithAuthorizationCode(String code, String deviceId, String state,
                                                                         String redirectUri, String codeVerifier,
                                                                         String userAgent, String ipAddress) {
        return exchangeAuthorizationCode(code, deviceId, state, redirectUri, codeVerifier)
                .flatMap(access -> loginWithAccessToken(access, userAgent, ipAddress));
    }

    @Transactional
    public Optional<AuthService.AuthResult> loginWithAccessToken(String accessToken, String userAgent, String ipAddress) {
        if (accessToken == null || accessToken.isBlank() || clientId == null || clientId.isBlank()) {
            return Optional.empty();
        }

        VkUserInfo info;
        try {
            info = fetchUserInfo(accessToken.trim());
        } catch (RestClientException e) {
            throw new IllegalStateException("VK ID временно недоступен. Попробуйте позже.", e);
        }
        if (info == null || info.user() == null || info.user().userId() == null || info.user().userId().isBlank()) {
            return Optional.empty();
        }

        String vkId = info.user().userId().trim();
        String email = trimOrNull(info.user().email());
        String phone = normalizePhone(info.user().phone());

        User user = userRepository.findByVkUserId(vkId).orElse(null);
        if (user == null && email != null) {
            user = userRepository.findByEmail(email).orElse(null);
        }
        if (user == null && phone != null) {
            user = userRepository.findByPhone(phone).orElse(null);
        }

        if (user == null) {
            user = User.builder()
                    .vkUserId(vkId)
                    .email(email)
                    .emailVerified(email != null)
                    .emailVerifiedAt(email != null ? Instant.now() : null)
                    .firstName(trimOrNull(info.user().firstName()))
                    .lastName(trimOrNull(info.user().lastName()))
                    .phone(phone)
                    .verificationStatus("not_verified")
                    .registeredAt(Instant.now())
                    .role("USER")
                    .balanceRub(BigDecimal.ZERO)
                    .build();
            user = userRepository.save(user);
            try {
                consentService.acceptAdultRegistrationConsents(user.getId(), false, ipAddress, userAgent);
            } catch (Exception e) {
                log.warn("VK ID: could not auto-accept registration consents: {}", e.getMessage());
            }
        } else {
            if (user.getVkUserId() == null || user.getVkUserId().isBlank()) {
                user.setVkUserId(vkId);
            }
            if ((user.getFirstName() == null || user.getFirstName().isBlank()) && trimOrNull(info.user().firstName()) != null) {
                user.setFirstName(trimOrNull(info.user().firstName()));
            }
            if ((user.getLastName() == null || user.getLastName().isBlank()) && trimOrNull(info.user().lastName()) != null) {
                user.setLastName(trimOrNull(info.user().lastName()));
            }
            if ((user.getEmail() == null || user.getEmail().isBlank()) && email != null) {
                user.setEmail(email);
                user.setEmailVerified(true);
                user.setEmailVerifiedAt(Instant.now());
            } else if (email != null && !user.isEmailVerified()) {
                user.setEmailVerified(true);
                user.setEmailVerifiedAt(Instant.now());
            }
            if ((user.getPhone() == null || user.getPhone().isBlank()) && phone != null) {
                user.setPhone(phone);
            }
            user = userRepository.save(user);
        }

        adminBootstrapService.promoteIfBootstrap(user);

        RefreshTokenService.TokenPair pair = refreshTokenService.issueForUser(user, userAgent, ipAddress);
        return Optional.of(new AuthService.AuthResult(pair.userId(), pair.accessToken(), pair.refreshToken()));
    }

    private VkUserInfo fetchUserInfo(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        body.add("client_id", clientId.trim());
        body.add("access_token", accessToken);

        HttpEntity<MultiValueMap<String, String>> req = new HttpEntity<>(body, headers);
        @SuppressWarnings("unchecked")
        Map<String, Object> raw = restTemplate.postForObject("https://id.vk.ru/oauth2/user_info", req, Map.class);
        if (raw == null) return null;
        Object resp = raw.get("user");
        if (resp == null) {
            Object nested = raw.get("response");
            if (nested instanceof Map<?, ?> m) {
                resp = m.get("user");
            }
        }
        if (resp instanceof Map<?, ?> u) {
            return new VkUserInfo(new VkUser(
                    asString(u.get("user_id")),
                    asString(u.get("first_name")),
                    asString(u.get("last_name")),
                    asString(u.get("email")),
                    asString(u.get("phone"))
            ));
        }
        return null;
    }

    private static String normalizePhone(String raw) {
        String t = trimOrNull(raw);
        if (t == null) return null;
        String digits = t.replaceAll("\\D", "");
        if (digits.length() == 11 && digits.startsWith("8")) {
            digits = "7" + digits.substring(1);
        }
        if (digits.length() == 10 && digits.startsWith("9")) {
            digits = "7" + digits;
        }
        if (digits.length() == 11 && digits.startsWith("7")) {
            return "+" + digits;
        }
        return t.startsWith("+") ? t : null;
    }

    private static String asString(Object v) {
        return v == null ? null : v.toString();
    }

    private static String trimOrNull(String s) {
        if (s == null || s.isBlank()) return null;
        return s.trim();
    }

    private record VkUserInfo(VkUser user) {}

    private record VkUser(String userId, String firstName, String lastName, String email, String phone) {}
}
