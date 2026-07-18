package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.LegalEntityProfile;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.LegalEntityProfileRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Карточка юрлица / ИП для уровня 3 (152-ФЗ, 115-ФЗ, банковский KYC бенефициара).
 */
@Service
@RequiredArgsConstructor
public class LegalEntityService {

    private final LegalEntityProfileRepository repository;
    private final UserRepository userRepository;
    private final BeneficiaryService beneficiaryService;

    @Transactional(readOnly = true)
    public Map<String, Object> status(UUID userId) {
        Map<String, Object> m = new HashMap<>();
        Optional<LegalEntityProfile> opt = repository.findById(userId);
        m.put("filled", opt.isPresent());
        m.put("required_fields", new String[]{
                "company_name", "inn", "ogrn", "legal_address", "signatory_name", "signatory_title"
        });
        m.put("checklist", Map.of(
                "company_name", "Полное наименование организации или ФИО ИП",
                "inn", "ИНН (10 — юрлицо, 12 — ИП)",
                "ogrn", "ОГРН (13) или ОГРНИП (15)",
                "legal_address", "Юридический адрес",
                "signatory_name", "ФИО единоличного исполнительного органа / ИП",
                "signatory_title", "Должность подписанта (Директор, ИП и т.п.)",
                "settlement_account", "Расчётный счёт для выплат (в шаге реквизитов)",
                "docs_hint", "По запросу: выписка ЕГРЮЛ/ЕГРИП, доверенность представителя"
        ));
        if (opt.isEmpty()) {
            m.put("message", "Для кабинета юрлица заполните реквизиты организации.");
            return m;
        }
        LegalEntityProfile p = opt.get();
        m.put("company_name", p.getCompanyName());
        m.put("inn", p.getInn());
        m.put("ogrn", p.getOgrn() != null ? p.getOgrn() : "");
        m.put("legal_address", p.getLegalAddress() != null ? p.getLegalAddress() : "");
        m.put("signatory_title", p.getSignatoryTitle() != null ? p.getSignatoryTitle() : "");
        m.put("signatory_name", p.getSignatoryName() != null ? p.getSignatoryName() : "");
        m.put("complete", isComplete(p));
        m.put("beneficiary_registered", beneficiaryService.hasRegistered(userId));
        return m;
    }

    @Transactional
    public Optional<Map<String, Object>> save(UUID userId, Map<String, Object> body) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null) return Optional.empty();

        String companyName = str(body.get("company_name"));
        String inn = digits(body.get("inn"));
        String ogrn = digits(body.get("ogrn"));
        String legalAddress = str(body.get("legal_address"));
        String signatoryTitle = str(body.get("signatory_title"));
        String signatoryName = str(body.get("signatory_name"));

        if (companyName.length() < 3) {
            return Optional.of(error("invalid_company", "Укажите полное наименование организации или ФИО ИП"));
        }
        if (!(inn.length() == 10 || inn.length() == 12)) {
            return Optional.of(error("invalid_inn", "ИНН: 10 цифр (юрлицо) или 12 (ИП)"));
        }
        if (!(ogrn.length() == 13 || ogrn.length() == 15)) {
            return Optional.of(error("invalid_ogrn", "Укажите ОГРН (13 цифр) или ОГРНИП (15 цифр)"));
        }
        if (legalAddress.length() < 10) {
            return Optional.of(error("invalid_address", "Укажите юридический адрес"));
        }
        if (signatoryName.length() < 3) {
            return Optional.of(error("invalid_signatory", "Укажите ФИО подписанта"));
        }
        if (signatoryTitle.isBlank()) {
            signatoryTitle = inn.length() == 12 ? "ИП" : "Директор";
        }

        Instant now = Instant.now();
        LegalEntityProfile p = repository.findById(userId).orElse(
                LegalEntityProfile.builder().userId(userId).createdAt(now).build());
        p.setCompanyName(companyName);
        p.setInn(inn);
        p.setOgrn(ogrn);
        p.setLegalAddress(legalAddress);
        p.setSignatoryTitle(signatoryTitle);
        p.setSignatoryName(signatoryName);
        if (p.getCreatedAt() == null) p.setCreatedAt(now);
        repository.save(p);

        if (!"legal_entity".equals(user.getAccountType())) {
            user.setAccountType("legal_entity");
            userRepository.save(user);
        }

        Map<String, Object> ok = new HashMap<>();
        ok.put("ok", true);
        ok.put("message", "Реквизиты юрлица сохранены");
        ok.put("complete", true);
        return Optional.of(ok);
    }

    private static boolean isComplete(LegalEntityProfile p) {
        String ogrn = p.getOgrn() != null ? p.getOgrn() : "";
        return p.getCompanyName() != null && p.getCompanyName().length() >= 3
                && p.getInn() != null && (p.getInn().length() == 10 || p.getInn().length() == 12)
                && (ogrn.length() == 13 || ogrn.length() == 15)
                && p.getLegalAddress() != null && p.getLegalAddress().length() >= 10
                && p.getSignatoryName() != null && p.getSignatoryName().length() >= 3;
    }

    private static String str(Object v) {
        return v != null ? v.toString().trim() : "";
    }

    private static String digits(Object v) {
        return str(v).replaceAll("[^0-9]", "");
    }

    private static Map<String, Object> error(String code, String message) {
        return Map.of("error", code, "message", message);
    }
}
