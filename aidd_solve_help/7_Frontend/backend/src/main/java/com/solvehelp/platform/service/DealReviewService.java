package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealReview;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.DealReviewRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DealReviewService {

    private final DealRepository dealRepository;
    private final DealReviewRepository dealReviewRepository;
    private final UserRepository userRepository;
    private final RentalListingRepository rentalListingRepository;
    private final TaskListingRepository taskListingRepository;

    private static String displayName(User u) {
        if (u == null) {
            return "Пользователь";
        }
        String fn = u.getFirstName() != null ? u.getFirstName().trim() : "";
        String ln = u.getLastName() != null ? u.getLastName().trim() : "";
        String both = (fn + " " + ln).trim();
        if (!both.isEmpty()) {
            return both;
        }
        if (u.getPhone() != null && !u.getPhone().isBlank()) {
            return u.getPhone();
        }
        return "Пользователь";
    }

    /** Поля для карты сделки: ожидается ли отзыв от текущего пользователя. */
    public void appendReviewFields(Deal d, UUID viewerId, Map<String, Object> m) {
        m.put("review_pending", false);
        m.put("review_target_user_id", "");
        if (viewerId == null || d == null) {
            return;
        }
        String st = d.getStatus() != null ? d.getStatus().trim() : "";
        if (!"completed".equals(st) && !"cancelled".equals(st)) {
            return;
        }
        UUID target = resolveCounterparty(d, viewerId);
        if (target == null) {
            return;
        }
        boolean pending = !dealReviewRepository.existsByDealIdAndReviewerId(d.getId(), viewerId);
        m.put("review_pending", pending);
        m.put("review_target_user_id", target.toString());
    }

    @Transactional
    public Optional<Map<String, Object>> submitReview(UUID dealId, UUID reviewerId, UUID targetUserId, int stars, String comment) {
        if (stars < 1 || stars > 5) {
            return Optional.empty();
        }
        Optional<Deal> opt = dealRepository.findById(dealId);
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        String st = opt.get().getStatus() != null ? opt.get().getStatus().trim() : "";
        if (!"completed".equals(st) && !"cancelled".equals(st)) {
            return Optional.empty();
        }
        Deal deal = opt.get();
        UUID expected = resolveCounterparty(deal, reviewerId);
        if (expected == null || !expected.equals(targetUserId)) {
            return Optional.empty();
        }
        if (dealReviewRepository.existsByDealIdAndReviewerId(dealId, reviewerId)) {
            return Optional.empty();
        }
        String cmt = comment != null ? comment.trim() : "";
        if (cmt.length() > 2000) {
            cmt = cmt.substring(0, 2000);
        }
        DealReview r = DealReview.builder()
                .id(UUID.randomUUID())
                .dealId(dealId)
                .reviewerId(reviewerId)
                .revieweeId(targetUserId)
                .stars(stars)
                .comment(cmt.isEmpty() ? null : cmt)
                .createdAt(Instant.now())
                .build();
        dealReviewRepository.save(r);
        recalcUserRating(targetUserId);
        Map<String, Object> out = new HashMap<>();
        out.put("ok", true);
        return Optional.of(out);
    }

    /** Отзывы для личного кабинета: оставленные пользователем и полученные им после сделок. */
    public Map<String, Object> getReviewsForProfile(UUID userId) {
        List<DealReview> leftRows = dealReviewRepository.findByReviewerIdOrderByCreatedAtDesc(userId);
        List<DealReview> receivedRows = dealReviewRepository.findByRevieweeIdOrderByCreatedAtDesc(userId);
        List<Map<String, Object>> left = new ArrayList<>();
        for (DealReview r : leftRows) {
            left.add(reviewToMap(r, true));
        }
        List<Map<String, Object>> received = new ArrayList<>();
        for (DealReview r : receivedRows) {
            received.add(reviewToMap(r, false));
        }
        Map<String, Object> out = new HashMap<>();
        out.put("left", left);
        out.put("received", received);
        return out;
    }

    /** Публичные отзывы о пользователе (только полученные). */
    public Map<String, Object> getPublicReceivedReviews(UUID userId) {
        List<DealReview> receivedRows = dealReviewRepository.findByRevieweeIdOrderByCreatedAtDesc(userId);
        List<Map<String, Object>> received = new ArrayList<>();
        for (DealReview r : receivedRows) {
            received.add(reviewToMap(r, false));
        }
        Map<String, Object> out = new HashMap<>();
        out.put("received", received);
        return out;
    }

    private Map<String, Object> reviewToMap(DealReview r, boolean viewerIsReviewer) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", r.getId().toString());
        m.put("rating", r.getStars());
        m.put("text", r.getComment() != null ? r.getComment() : "");
        m.put("date", r.getCreatedAt().toString());
        m.put("deal_id", r.getDealId().toString());
        if (viewerIsReviewer) {
            User target = userRepository.findById(r.getRevieweeId()).orElse(null);
            m.put("author", displayName(target));
        } else {
            User author = userRepository.findById(r.getReviewerId()).orElse(null);
            m.put("author", displayName(author));
        }
        String listingTitle = "";
        Optional<Deal> dealOpt = dealRepository.findById(r.getDealId());
        if (dealOpt.isPresent()) {
            Deal deal = dealOpt.get();
            if (deal.getRentalListingId() != null) {
                listingTitle = rentalListingRepository.findById(deal.getRentalListingId())
                        .map(RentalListing::getTitle).orElse("");
            } else if (deal.getTaskListingId() != null) {
                listingTitle = taskListingRepository.findById(deal.getTaskListingId())
                        .map(t -> {
                            String d = t.getDescription();
                            if (d == null) {
                                return "";
                            }
                            int nl = d.indexOf('\n');
                            return nl > 0 ? d.substring(0, nl).trim() : d.trim();
                        })
                        .orElse("");
            }
        }
        m.put("listing_title", listingTitle);
        return m;
    }

    private void recalcUserRating(UUID userId) {
        long cnt = dealReviewRepository.countByRevieweeId(userId);
        Double avg = dealReviewRepository.averageStarsByRevieweeId(userId);
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) {
            return;
        }
        if (cnt <= 0) {
            u.setRatingAvg(null);
            u.setRatingCount(0);
        } else {
            u.setRatingAvg(BigDecimal.valueOf(avg != null ? avg : 0).setScale(2, RoundingMode.HALF_UP));
            u.setRatingCount((int) cnt);
        }
        userRepository.save(u);
    }

    private UUID resolveCounterparty(Deal d, UUID viewerId) {
        if ("rental".equals(d.getDealType())) {
            if (viewerId.equals(d.getTenantId())) {
                return d.getLandlordId();
            }
            if (viewerId.equals(d.getLandlordId())) {
                return d.getTenantId();
            }
            return null;
        }
        if ("task".equals(d.getDealType())) {
            if (viewerId.equals(d.getCustomerId())) {
                return d.getExecutorId();
            }
            if (viewerId.equals(d.getExecutorId())) {
                return d.getCustomerId();
            }
            return null;
        }
        return null;
    }
}
