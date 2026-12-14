package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.util.UserSignupChannel;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminUsersService {

    public static final String ERR_STAFF_SECTION_ONLY = "staff_section_only";

    private final UserRepository userRepository;
    private final DealRepository dealRepository;
    private final RentalListingRepository rentalListingRepository;
    private final TaskListingRepository taskListingRepository;
    private final AdminAuditService adminAuditService;
    private final UserPresenceService userPresenceService;
    private final AdminBootstrapService adminBootstrapService;

    public Map<String, Object> list(String query, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        String q = query != null ? query.trim() : "";
        Page<User> result;
        if (!q.isEmpty() && q.length() == 36 && q.contains("-")) {
            try {
                UUID id = UUID.fromString(q);
                Optional<User> found = userRepository.findById(id);
                if (found.isPresent()) {
                    result = new org.springframework.data.domain.PageImpl<>(
                            List.of(found.get()), PageRequest.of(p, s), 1);
                } else {
                    result = Page.empty(PageRequest.of(p, s));
                }
            } catch (IllegalArgumentException e) {
                result = userRepository.search(q, PageRequest.of(p, s));
            }
        } else {
            result = userRepository.search(q, PageRequest.of(p, s));
        }
        List<Map<String, Object>> items = result.getContent().stream().map(this::userSummary).toList();
        Map<String, Object> out = new HashMap<>();
        out.put("items", items);
        out.put("page", p);
        out.put("size", s);
        out.put("total", result.getTotalElements());
        out.put("total_pages", result.getTotalPages());
        out.put("online_count", userPresenceService.countOnline());
        return out;
    }

    public Optional<Map<String, Object>> detail(UUID userId) {
        return userRepository.findById(userId).map(u -> {
            Map<String, Object> m = userSummary(u);
            List<Map<String, Object>> deals = new ArrayList<>();
            for (Deal d : dealRepository.findByTenantIdOrLandlordIdOrCustomerIdOrExecutorId(
                    userId, userId, userId, userId)) {
                Map<String, Object> dm = new HashMap<>();
                dm.put("id", d.getId().toString());
                dm.put("deal_type", d.getDealType());
                dm.put("status", d.getStatus());
                dm.put("total_amount", d.getTotalAmountRub() != null ? d.getTotalAmountRub().toPlainString() : "0");
                deals.add(dm);
            }
            m.put("deals", deals);

            List<Map<String, Object>> listings = new ArrayList<>();
            for (RentalListing r : rentalListingRepository.findByOwnerIdOrderByCreatedAtDesc(userId)) {
                Map<String, Object> lm = new HashMap<>();
                lm.put("id", r.getId().toString());
                lm.put("listing_type", "rental");
                lm.put("title", r.getTitle());
                lm.put("listing_status", r.getListingStatus());
                lm.put("moderation_status", r.getModerationStatus());
                listings.add(lm);
            }
            for (TaskListing t : taskListingRepository.findByCustomerIdOrderByCreatedAtDesc(userId)) {
                Map<String, Object> lm = new HashMap<>();
                lm.put("id", t.getId().toString());
                lm.put("listing_type", "task");
                lm.put("title", firstLine(t.getDescription()));
                lm.put("listing_status", t.getListingStatus());
                lm.put("moderation_status", t.getModerationStatus());
                listings.add(lm);
            }
            m.put("listings", listings);
            return m;
        });
    }

    @Transactional
    public boolean suspend(UUID adminId, UUID userId, String reason) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null || "deleted".equals(u.getAccountStatus())) {
            return false;
        }
        if ("ADMIN".equals(u.getRole()) || "CEO".equals(u.getRole())) {
            return false;
        }
        if ("suspended".equals(u.getAccountStatus())) {
            return false;
        }
        u.setAccountStatus("suspended");
        userRepository.save(u);
        adminAuditService.log(adminId, "user_suspend", null, userId, null, reason, null);
        return true;
    }

    @Transactional
    public boolean reactivate(UUID adminId, UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null || !"suspended".equals(u.getAccountStatus())) {
            return false;
        }
        u.setAccountStatus("active");
        userRepository.save(u);
        adminAuditService.log(adminId, "user_reactivate", null, userId, null, null, null);
        return true;
    }

    /**
     * Роли админ-панели больше не назначаются через карточку пользователя —
     * доступы сотрудников выдаются в разделе «Сотрудники» (StaffInviteService).
     * Роль пользователя по-прежнему читается для отображения.
     * @return всегда код ошибки ({@link #ERR_STAFF_SECTION_ONLY} для валидного запроса)
     */
    public String setRole(UUID actorId, UUID targetUserId, String rawRole) {
        if (actorId == null || targetUserId == null) {
            return "unauthorized";
        }
        return ERR_STAFF_SECTION_ONLY;
    }

    private Map<String, Object> userSummary(User u) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", u.getId().toString());
        m.put("phone", u.getPhone() != null ? u.getPhone() : "");
        m.put("display_name", UserDisplayName.from(u));
        m.put("email", u.getEmail() != null ? u.getEmail() : "");
        m.put("email_verified", u.isEmailVerified());
        m.put("vk_user_id", u.getVkUserId() != null ? u.getVkUserId() : "");
        m.put("signup_channel", UserSignupChannel.of(u));
        m.put("has_parent", u.getParentId() != null);
        m.put("role", u.getRole() != null ? u.getRole() : "USER");
        m.put("is_platform_owner", adminBootstrapService.isPlatformOwner(u));
        m.put("account_status", u.getAccountStatus() != null ? u.getAccountStatus() : "active");
        m.put("verification_status", u.getVerificationStatus());
        m.put("verification_level", u.getVerificationLevel() != null ? u.getVerificationLevel() : 1);
        m.put("registered_at", u.getRegisteredAt() != null ? u.getRegisteredAt().toString() : "");
        if (u.getLastSeenAt() != null) {
            m.put("last_seen_at", u.getLastSeenAt().toString());
        }
        m.put("online", UserPresenceService.isOnline(u.getLastSeenAt()));
        BigDecimal bal = u.getBalanceRub() != null ? u.getBalanceRub() : BigDecimal.ZERO;
        m.put("balance_rub", bal.toPlainString());
        return m;
    }

    private static String firstLine(String description) {
        if (description == null || description.isBlank()) {
            return "Задание";
        }
        String line = description.split("\\R", 2)[0].trim();
        return line.length() > 80 ? line.substring(0, 77) + "..." : line;
    }
}
