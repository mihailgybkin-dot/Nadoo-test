package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.UserConsent;
import com.solvehelp.platform.repository.UserConsentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ConsentService {

    public static final String DOC_PD_CONSENT = "pd_consent";
    public static final String DOC_OFFER = "public_offer";
    public static final String DOC_RULES = "listing_rules";
    public static final String DOC_PEP = "pep_consent";
    public static final String DOC_MARKETING = "marketing";

    private static final List<Map<String, String>> LEGAL_DOCS = List.of(
            Map.of("type", "privacy_policy", "version", "1.0", "title", "Политика обработки ПДн", "url", "/legal/01_privacy_policy.pdf"),
            Map.of("type", DOC_PD_CONSENT, "version", "1.0", "title", "Согласие на обработку ПДн", "url", "/legal/02_pd_consent.pdf"),
            Map.of("type", "user_agreement", "version", "1.0", "title", "Пользовательское соглашение", "url", "/legal/03_user_agreement.pdf"),
            Map.of("type", DOC_OFFER, "version", "1.0", "title", "Публичная оферта", "url", "/legal/04_public_offer.pdf"),
            Map.of("type", "cookie_policy", "version", "1.0", "title", "Политика cookie", "url", "/legal/05_cookie_policy.pdf"),
            Map.of("type", DOC_PEP, "version", "1.0", "title", "Согласие на ПЭП", "url", "/legal/06_pep_consent.pdf"),
            Map.of("type", "family_rules", "version", "1.0", "title", "Правила семейного сервиса", "url", "/legal/07_family_rules.pdf"),
            Map.of("type", "verification_guide", "version", "1.0", "title", "Порядок верификации", "url", "/legal/08_verification_guide.pdf"),
            Map.of("type", DOC_RULES, "version", "1.0", "title", "Правила объявлений и сделок", "url", "/legal/09_listing_rules.pdf"),
            Map.of("type", "subscription_terms", "version", "1.0", "title", "Условия подписки", "url", "/legal/10_subscription_terms.pdf"),
            Map.of("type", "tariffs", "version", "1.0", "title", "Тарифы и лимиты", "url", "/legal/11_tariffs.pdf"),
            Map.of("type", "yookassa_terms", "version", "1.0", "title", "Условия оплаты ЮKassa", "url", "/legal/12_yookassa_terms.pdf")
    );

    private final UserConsentRepository userConsentRepository;
    private final VerificationLevelService verificationLevelService;

    public List<Map<String, String>> listDocuments() {
        return LEGAL_DOCS;
    }

    public boolean hasConsent(UUID userId, String documentType) {
        return userId != null && documentType != null
                && userConsentRepository.existsByUserIdAndDocumentType(userId, documentType.trim());
    }

    @Transactional
    public boolean accept(UUID userId, String documentType, String version, String ip, String userAgent) {
        if (userId == null || documentType == null || documentType.isBlank()) {
            return false;
        }
        String ver = version != null && !version.isBlank() ? version.trim() : "1.0";
        if (userConsentRepository.existsByUserIdAndDocumentType(userId, documentType.trim())) {
            return true;
        }
        userConsentRepository.save(UserConsent.builder()
                .userId(userId)
                .documentType(documentType.trim())
                .documentVersion(ver)
                .acceptedAt(Instant.now())
                .ipAddress(ip)
                .userAgent(userAgent)
                .build());
        verificationLevelService.refreshIdentifiedLevel(userId);
        return true;
    }
}
