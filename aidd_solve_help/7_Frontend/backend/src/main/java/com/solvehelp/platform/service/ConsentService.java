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



    public static final String DOC_PRIVACY = "privacy_policy";

    public static final String DOC_PD_CONSENT = "pd_consent";

    public static final String DOC_PARENTAL_PD_CONSENT = "parental_pd_consent";

    public static final String DOC_OFFER = "public_offer";

    public static final String DOC_RULES = "listing_rules";

    public static final String DOC_FAMILY_RULES = "family_rules";

    public static final String DOC_PEP = "pep_consent";

    public static final String DOC_MARKETING = "marketing";



    /** Актуальная версия пакета документов (legal/source/build_legal_pack.py). */

    public static final String DOCS_VERSION = "2.1";



    private static final List<Map<String, String>> LEGAL_DOCS = List.of(

            Map.of("type", DOC_PRIVACY, "version", DOCS_VERSION, "title", "Политика обработки персональных данных", "url", "/legal/01_privacy_policy.pdf"),

            Map.of("type", DOC_PD_CONSENT, "version", DOCS_VERSION, "title", "Согласие на обработку персональных данных (в т.ч. для передачи в банк для выплат)", "url", "/legal/02_pd_consent.pdf"),

            Map.of("type", DOC_PARENTAL_PD_CONSENT, "version", DOCS_VERSION, "title", "Согласие законного представителя (ПДн ребёнка)", "url", "/legal/03_parental_pd_consent.pdf"),

            Map.of("type", "user_agreement", "version", DOCS_VERSION, "title", "Пользовательское соглашение", "url", "/legal/04_user_agreement.pdf"),

            Map.of("type", DOC_OFFER, "version", DOCS_VERSION, "title", "Публичная оферта", "url", "/legal/05_public_offer.pdf"),

            Map.of("type", "cookie_policy", "version", DOCS_VERSION, "title", "Политика использования Cookie", "url", "/legal/06_cookie_policy.pdf"),

            Map.of("type", "pep_regulation", "version", DOCS_VERSION, "title", "Регламент использования ПЭП", "url", "/legal/07_pep_regulation.pdf"),

            Map.of("type", DOC_PEP, "version", DOCS_VERSION, "title", "Согласие на использование ПЭП", "url", "/legal/08_pep_consent.pdf"),

            Map.of("type", DOC_MARKETING, "version", DOCS_VERSION, "title", "Согласие на рекламные сообщения", "url", "/legal/09_marketing_consent.pdf"),

            Map.of("type", DOC_FAMILY_RULES, "version", DOCS_VERSION, "title", "Правила семейного сервиса и детского кабинета", "url", "/legal/10_family_rules.pdf"),

            Map.of("type", "verification_guide", "version", DOCS_VERSION, "title", "Порядок идентификации и верификации", "url", "/legal/11_verification_rules.pdf"),

            Map.of("type", DOC_RULES, "version", DOCS_VERSION, "title", "Правила объявлений и сделок", "url", "/legal/12_listing_rules.pdf"),

            Map.of("type", "moderation_rules", "version", DOCS_VERSION, "title", "Правила модерации и блокировки", "url", "/legal/13_moderation_rules.pdf"),

            Map.of("type", "prohibited_items", "version", DOCS_VERSION, "title", "Политика запрещённых товаров и услуг", "url", "/legal/14_prohibited_items.pdf"),

            Map.of("type", "refund_policy", "version", DOCS_VERSION, "title", "Политика возвратов, отмен и споров", "url", "/legal/15_refund_policy.pdf"),

            Map.of("type", "deposit_rules", "version", DOCS_VERSION, "title", "Порядок работы залога, расчётов и выплат", "url", "/legal/16_deposit_rules.pdf"),

            Map.of("type", "tariffs", "version", DOCS_VERSION, "title", "Тарифы, лимиты и комиссии", "url", "/legal/17_tariffs.pdf"),

            Map.of("type", "subscription_terms", "version", DOCS_VERSION, "title", "Условия подписки Nadoo (199 ₽/мес)", "url", "/legal/18_subscription_terms.pdf"),

            Map.of("type", "yookassa_terms", "version", DOCS_VERSION, "title", "Условия оплаты через платёжного партнёра", "url", "/legal/19_yookassa_terms.pdf"),

            Map.of("type", "payment_security_policy", "version", DOCS_VERSION, "title", "Политика безопасности платежей", "url", "/legal/payment-security.html"),

            Map.of("type", "rental_contract_template", "version", DOCS_VERSION, "title", "Типовой договор аренды", "url", "/legal/20_rental_contract_template.pdf"),

            Map.of("type", "task_contract_template", "version", DOCS_VERSION, "title", "Типовой договор выполнения задания", "url", "/legal/21_task_contract_template.pdf"),

            Map.of("type", "offline_safety_rules", "version", DOCS_VERSION, "title", "Правила безопасности offline-сделок", "url", "/legal/22_offline_safety_rules.pdf")

    );



    private final UserConsentRepository userConsentRepository;

    private final VerificationLevelService verificationLevelService;



    public List<Map<String, String>> listDocuments() {

        return LEGAL_DOCS;

    }



    public boolean hasConsent(UUID userId, String documentType) {

        return hasConsentForVersion(userId, documentType, DOCS_VERSION);

    }



    public boolean hasConsentForVersion(UUID userId, String documentType, String requiredVersion) {

        if (userId == null || documentType == null || documentType.isBlank()) {

            return false;

        }

        // Любая зафиксированная версия согласия считается принятой (1.0 и 1.1 равнозначны для гейтов).
        return userConsentRepository.findFirstByUserIdAndDocumentTypeOrderByAcceptedAtDesc(userId, documentType.trim())

                .isPresent();

    }



    public boolean needsReconsent(UUID userId, String documentType) {

        if (userId == null || documentType == null || documentType.isBlank()) {

            return true;

        }

        return !hasConsent(userId, documentType);

    }



    @Transactional

    public boolean accept(UUID userId, String documentType, String version, String ip, String userAgent) {

        if (userId == null || documentType == null || documentType.isBlank()) {

            return false;

        }

        String type = documentType.trim();

        String ver = version != null && !version.isBlank() ? version.trim() : DOCS_VERSION;

        var existing = userConsentRepository.findFirstByUserIdAndDocumentTypeOrderByAcceptedAtDesc(userId, type);

        if (existing.isPresent() && ver.equals(existing.get().getDocumentVersion())) {

            return true;

        }

        UserConsent row = existing.orElseGet(() -> UserConsent.builder()

                .userId(userId)

                .documentType(type)

                .build());

        row.setDocumentVersion(ver);

        row.setAcceptedAt(Instant.now());

        row.setIpAddress(ip);

        row.setUserAgent(userAgent);

        userConsentRepository.save(row);

        verificationLevelService.refreshIdentifiedLevel(userId);

        return true;

    }



    /** Согласия при регистрации взрослого — атомарно с созданием аккаунта. */

    @Transactional

    public void acceptAdultRegistrationConsents(UUID userId, boolean marketing, String ip, String userAgent) {

        requireAccept(userId, DOC_PRIVACY, ip, userAgent);

        requireAccept(userId, DOC_PD_CONSENT, ip, userAgent);

        requireAccept(userId, DOC_OFFER, ip, userAgent);

        requireAccept(userId, DOC_RULES, ip, userAgent);

        requireAccept(userId, DOC_PEP, ip, userAgent);

        if (marketing) {

            requireAccept(userId, DOC_MARKETING, ip, userAgent);

        }

    }



    /** Минимум для ребёнка при регистрации — оферта/ПДн даёт родитель позже. */

    @Transactional

    public void acceptChildRegistrationConsents(UUID userId, String ip, String userAgent) {

        requireAccept(userId, DOC_PRIVACY, ip, userAgent);

    }



    /** Согласия законного представителя за ребёнка при привязке в семейном кабинете. */

    @Transactional

    public void acceptParentalConsentsForChild(UUID childUserId, String ip, String userAgent) {

        requireAccept(childUserId, DOC_PARENTAL_PD_CONSENT, ip, userAgent);

        requireAccept(childUserId, DOC_PD_CONSENT, ip, userAgent);

        requireAccept(childUserId, DOC_OFFER, ip, userAgent);

        requireAccept(childUserId, DOC_RULES, ip, userAgent);

        requireAccept(childUserId, DOC_FAMILY_RULES, ip, userAgent);

    }



    private void requireAccept(UUID userId, String documentType, String ip, String userAgent) {

        if (!accept(userId, documentType, DOCS_VERSION, ip, userAgent)) {

            throw new IllegalStateException("Не удалось зафиксировать согласие: " + documentType);

        }

    }

}


