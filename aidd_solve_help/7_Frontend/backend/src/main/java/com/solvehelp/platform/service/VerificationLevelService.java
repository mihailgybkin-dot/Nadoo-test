package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Subscription;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.ListingPublishEventRepository;
import com.solvehelp.platform.repository.OfferRepository;
import com.solvehelp.platform.repository.SubscriptionRepository;
import com.solvehelp.platform.repository.UserConsentRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class VerificationLevelService {

    public static final int LEVEL_PHONE = 1;
    public static final int LEVEL_IDENTIFIED = 2;
    /** Уровень 3 — активная подписка после уровня 2. */
    public static final int LEVEL_LEGAL = 3;
    public static final int MONTHLY_LISTING_LIMIT = 10;

    private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");

    private final UserRepository userRepository;
    private final OfferRepository offerRepository;
    private final UserConsentRepository userConsentRepository;
    private final ListingPublishEventRepository listingPublishEventRepository;
    private final SubscriptionRepository subscriptionRepository;

    public int levelOf(UUID userId) {
        return userRepository.findById(userId).map(User::getVerificationLevel).orElse(LEVEL_PHONE);
    }

    public boolean canBrowse(UUID userId) {
        return userRepository.findById(userId).isPresent();
    }

    public boolean canRespondToListing(UUID userId) {
        return levelOf(userId) >= LEVEL_IDENTIFIED;
    }

    public boolean canUseDealChat(UUID userId) {
        return levelOf(userId) >= LEVEL_IDENTIFIED;
    }

    public boolean canSignActs(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        return u != null && u.getVerificationLevel() >= LEVEL_IDENTIFIED && u.isEmailVerified();
    }

    public boolean hasActiveLegalSubscription(UUID userId) {
        return subscriptionRepository.findFirstByUserIdAndStatusOrderByCreatedAtDesc(userId, "active")
                .filter(s -> s.getPeriodEnd() == null || s.getPeriodEnd().isAfter(Instant.now()))
                .isPresent();
    }

    public boolean canPublishListing(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        return u != null && u.getVerificationLevel() >= LEVEL_IDENTIFIED;
    }

    public int countListingsThisMonth(UUID userId) {
        YearMonth ym = YearMonth.now(MOSCOW);
        Instant from = ym.atDay(1).atStartOfDay(MOSCOW).toInstant();
        Instant to = ym.plusMonths(1).atDay(1).atStartOfDay(MOSCOW).toInstant();
        return listingPublishEventRepository.countByUserIdAndPublishedAtGreaterThanEqualAndPublishedAtLessThan(
                userId, from, to);
    }

    public int remainingListingsThisMonth(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null || u.getVerificationLevel() < LEVEL_IDENTIFIED) return 0;
        return Integer.MAX_VALUE;
    }

    public void recordListingPublished(UUID userId, String listingType, UUID listingId) {
        listingPublishEventRepository.save(com.solvehelp.platform.domain.ListingPublishEvent.builder()
                .userId(userId)
                .listingType(listingType)
                .listingId(listingId)
                .publishedAt(Instant.now())
                .build());
    }

    /**
     * Всем верифицированным пользователям (уровень ≥ 2) автоматически присваивается уровень 3.
     */
    @Transactional
    public void syncLegalLevelFromSubscription(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) return;
        int level = u.getVerificationLevel() != null ? u.getVerificationLevel() : LEVEL_PHONE;
        if (level >= LEVEL_IDENTIFIED && level < LEVEL_LEGAL) {
            u.setVerificationLevel(LEVEL_LEGAL);
            userRepository.save(u);
        }
    }

    /**
     * Пересчёт верификации: документ + оферта + ПДн + email → сразу уровень 3.
     */
    public void refreshIdentifiedLevel(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) return;
        if (u.getVerificationLevel() >= LEVEL_LEGAL) return;
        boolean docOk = "verified".equalsIgnoreCase(u.getVerificationStatus())
                || "VERIFIED".equalsIgnoreCase(u.getVerificationStatus());
        boolean offerOk = !offerRepository.findByUserIdOrderBySignedAtDesc(userId).isEmpty()
                || userConsentRepository.existsByUserIdAndDocumentType(userId, "public_offer");
        boolean pdConsent = userConsentRepository.existsByUserIdAndDocumentType(userId, "pd_consent");
        if (docOk && offerOk && pdConsent && u.isEmailVerified()) {
            u.setVerificationLevel(LEVEL_LEGAL);
            userRepository.save(u);
        }
    }

    public OptionalPublishBlock checkPublishBlock(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) {
            return new OptionalPublishBlock(true, "verification_required", "Пройдите верификацию уровня 2");
        }
        if (u.getVerificationLevel() < LEVEL_IDENTIFIED) {
            return new OptionalPublishBlock(true, "verification_required",
                    "Для публикации объявлений пройдите верификацию: ФИО, email, документ, оферта и согласие на обработку ПДн");
        }
        if (!canPublishListing(userId)) {
            return new OptionalPublishBlock(true, "quota_exceeded",
                    "Лимит 10 объявлений в месяц исчерпан. Оформите подписку — 199 ₽/мес");
        }
        return new OptionalPublishBlock(false, null, null);
    }

    public record OptionalPublishBlock(boolean blocked, String code, String message) {}
}
