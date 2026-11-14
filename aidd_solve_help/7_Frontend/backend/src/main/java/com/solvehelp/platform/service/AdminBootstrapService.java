package com.solvehelp.platform.service;

import com.solvehelp.platform.config.AdminProperties;
import com.solvehelp.platform.domain.Offer;
import com.solvehelp.platform.domain.Subscription;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserConsent;
import com.solvehelp.platform.repository.OfferRepository;
import com.solvehelp.platform.repository.SubscriptionRepository;
import com.solvehelp.platform.repository.UserConsentRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminBootstrapService {

    private static final List<String> OWNER_CONSENT_TYPES = List.of(
            ConsentService.DOC_PRIVACY,
            ConsentService.DOC_PD_CONSENT,
            ConsentService.DOC_OFFER,
            ConsentService.DOC_RULES,
            ConsentService.DOC_PEP,
            ConsentService.DOC_MARKETING
    );

    private final AdminProperties adminProperties;
    private final UserRepository userRepository;
    private final OfferRepository offerRepository;
    private final UserConsentRepository userConsentRepository;
    private final SubscriptionRepository subscriptionRepository;

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void promoteBootstrapAdminsOnStartup() {
        int promoted = promoteBootstrapAdmins();
        if (promoted > 0) {
            log.info("Admin bootstrap: promoted {} user(s) to ADMIN / full verify", promoted);
        }
    }

    /** Выдать ADMIN (и полную верификацию для bootstrap-email) при входе/регистрации. */
    @Transactional
    public void promoteIfBootstrap(User user) {
        if (user == null) {
            return;
        }
        boolean phoneMatch = user.getPhone() != null && isBootstrapPhone(user.getPhone());
        boolean emailMatch = user.getEmail() != null && isBootstrapEmail(user.getEmail());
        if (!phoneMatch && !emailMatch) {
            return;
        }
        ensureAdminAndFullVerify(user, emailMatch);
    }

    /** @deprecated use {@link #promoteIfBootstrap(User)} */
    @Transactional
    public void promoteIfBootstrapPhone(User user) {
        promoteIfBootstrap(user);
    }

    @Transactional
    public int promoteBootstrapAdmins() {
        Set<String> phoneVariants = bootstrapPhoneVariants();
        Set<String> emails = bootstrapEmailsNormalized();
        if (phoneVariants.isEmpty() && emails.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (User u : userRepository.findAll()) {
            boolean phoneMatch = u.getPhone() != null && !u.getPhone().isBlank()
                    && phoneVariants.contains(normalizeDigits(u.getPhone()));
            boolean emailMatch = u.getEmail() != null && !u.getEmail().isBlank()
                    && emails.contains(normalizeEmail(u.getEmail()));
            if (!phoneMatch && !emailMatch) {
                continue;
            }
            if (ensureAdminAndFullVerify(u, emailMatch)) {
                count++;
            }
        }
        return count;
    }

    /**
     * @return true если что-то изменили
     */
    private boolean ensureAdminAndFullVerify(User user, boolean fullVerify) {
        boolean changed = false;
        if (!"ADMIN".equals(user.getRole())) {
            user.setRole("ADMIN");
            changed = true;
            log.info("Admin bootstrap: granted ADMIN to {}", identityLabel(user));
        }
        if (fullVerify) {
            if (applyFullVerification(user)) {
                changed = true;
            }
        }
        if (changed) {
            userRepository.save(user);
        }
        return changed;
    }

    private boolean applyFullVerification(User user) {
        boolean changed = false;
        Instant now = Instant.now();

        if (!"verified".equalsIgnoreCase(user.getVerificationStatus())) {
            user.setVerificationStatus("verified");
            changed = true;
        }
        if (user.getVerificationLevel() == null || user.getVerificationLevel() < VerificationLevelService.LEVEL_LEGAL) {
            user.setVerificationLevel(VerificationLevelService.LEVEL_LEGAL);
            changed = true;
        }
        if (!user.isEmailVerified()) {
            user.setEmailVerified(true);
            user.setEmailVerifiedAt(now);
            changed = true;
        }
        if (user.getPepConsentAt() == null) {
            user.setPepConsentAt(now);
            changed = true;
        }

        if (offerRepository.findByUserIdOrderBySignedAtDesc(user.getId()).isEmpty()) {
            offerRepository.save(Offer.builder()
                    .userId(user.getId())
                    .signedAt(now)
                    .documentVersion(ConsentService.DOCS_VERSION)
                    .build());
            changed = true;
        }

        for (String docType : OWNER_CONSENT_TYPES) {
            if (!userConsentRepository.existsByUserIdAndDocumentType(user.getId(), docType)) {
                userConsentRepository.save(UserConsent.builder()
                        .userId(user.getId())
                        .documentType(docType)
                        .documentVersion(ConsentService.DOCS_VERSION)
                        .acceptedAt(now)
                        .build());
                changed = true;
            }
        }

        boolean hasActiveSub = subscriptionRepository
                .findFirstByUserIdAndStatusOrderByCreatedAtDesc(user.getId(), "active")
                .filter(s -> s.getPeriodEnd() == null || s.getPeriodEnd().isAfter(now))
                .isPresent();
        if (!hasActiveSub) {
            subscriptionRepository.save(Subscription.builder()
                    .userId(user.getId())
                    .status("active")
                    .amountRub(new BigDecimal("199.00"))
                    .yookassaPaymentId("bootstrap-owner")
                    .periodStart(now)
                    .periodEnd(now.plus(3650, ChronoUnit.DAYS))
                    .createdAt(now)
                    .build());
            changed = true;
        }

        if (changed) {
            log.info("Admin bootstrap: full verification (level 3) for {}", identityLabel(user));
        }
        return changed;
    }

    public boolean isBootstrapPhone(String phone) {
        return bootstrapPhoneVariants().contains(normalizeDigits(phone));
    }

    public boolean isBootstrapEmail(String email) {
        return bootstrapEmailsNormalized().contains(normalizeEmail(email));
    }

    /** Владелец платформы (bootstrap email/телефон из app.admin). */
    public boolean isPlatformOwner(User user) {
        if (user == null) {
            return false;
        }
        if (user.getEmail() != null && !user.getEmail().isBlank() && isBootstrapEmail(user.getEmail())) {
            return true;
        }
        return user.getPhone() != null && !user.getPhone().isBlank() && isBootstrapPhone(user.getPhone());
    }

    private Set<String> bootstrapPhoneVariants() {
        Set<String> out = new HashSet<>();
        for (String raw : adminProperties.getBootstrapPhones()) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            out.add(normalizeDigits(raw.trim()));
        }
        return out;
    }

    private Set<String> bootstrapEmailsNormalized() {
        Set<String> out = new HashSet<>();
        for (String raw : adminProperties.getBootstrapEmails()) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            out.add(normalizeEmail(raw));
        }
        return out;
    }

    static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    static String normalizeDigits(String phone) {
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < phone.length(); i++) {
            char c = phone.charAt(i);
            if (c >= '0' && c <= '9') {
                digits.append(c);
            }
        }
        String d = digits.toString();
        if (d.length() == 11 && d.startsWith("8")) {
            return "7" + d.substring(1);
        }
        if (d.length() == 10 && d.startsWith("9")) {
            return "7" + d;
        }
        return d;
    }

    private static String identityLabel(User user) {
        if (user.getEmail() != null && !user.getEmail().isBlank()) {
            return maskEmail(user.getEmail());
        }
        return maskPhone(user.getPhone());
    }

    private static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }

    private static String maskPhone(String phone) {
        if (phone == null) {
            return "***";
        }
        String d = normalizeDigits(phone);
        if (d.length() < 4) {
            return "***";
        }
        return "***" + d.substring(d.length() - 4);
    }
}
