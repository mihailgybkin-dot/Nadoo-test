package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.web.listings.RentalListingMapper;
import com.solvehelp.platform.web.listings.TaskListingMapper;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminListingsService {

    private final RentalListingRepository rentalListingRepository;
    private final TaskListingRepository taskListingRepository;
    private final UserRepository userRepository;
    private final AdminAuditService adminAuditService;

    public Map<String, Object> list(String listingType, String moderationStatus, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        String type = listingType != null ? listingType.trim().toLowerCase() : "rental";
        String status = moderationStatus != null && !moderationStatus.isBlank() ? moderationStatus.trim() : null;

        List<Map<String, Object>> items = new ArrayList<>();
        long total;
        if ("task".equals(type)) {
            Page<TaskListing> result = taskListingRepository.adminList(status, PageRequest.of(p, s));
            items = result.getContent().stream().map(this::taskSummary).toList();
            total = result.getTotalElements();
        } else {
            Page<RentalListing> result = rentalListingRepository.adminList(status, PageRequest.of(p, s));
            items = result.getContent().stream().map(this::rentalSummary).toList();
            total = result.getTotalElements();
        }

        Map<String, Object> out = new HashMap<>();
        out.put("items", items);
        out.put("page", p);
        out.put("size", s);
        out.put("total", total);
        out.put("listing_type", type);
        return out;
    }

    public Optional<Map<String, Object>> rentalDetail(UUID id) {
        return rentalListingRepository.findById(id).map(r -> {
            Map<String, Object> m = new HashMap<>(RentalListingMapper.toMap(r, true));
            m.put("listing_type", "rental");
            m.put("moderation_status", r.getModerationStatus());
            m.put("moderation_note", r.getModerationNote() != null ? r.getModerationNote() : "");
            if (r.getModeratedAt() != null) {
                m.put("moderated_at", r.getModeratedAt().toString());
            }
            userRepository.findById(r.getOwnerId()).ifPresent(u -> {
                m.put("owner_display_name", UserDisplayName.from(u));
                m.put("owner_phone", u.getPhone() != null ? u.getPhone() : "");
            });
            return m;
        });
    }

    public Optional<Map<String, Object>> taskDetail(UUID id) {
        return taskListingRepository.findById(id).map(t -> {
            Map<String, Object> m = new HashMap<>(TaskListingMapper.toDetailMap(t));
            m.put("listing_type", "task");
            m.put("moderation_status", t.getModerationStatus());
            m.put("moderation_note", t.getModerationNote() != null ? t.getModerationNote() : "");
            if (t.getModeratedAt() != null) {
                m.put("moderated_at", t.getModeratedAt().toString());
            }
            userRepository.findById(t.getCustomerId()).ifPresent(u -> {
                m.put("owner_display_name", UserDisplayName.from(u));
                m.put("owner_phone", u.getPhone() != null ? u.getPhone() : "");
                m.put("customer_id", t.getCustomerId().toString());
            });
            return m;
        });
    }

    @Transactional
    public boolean approveRental(UUID adminId, UUID listingId) {
        RentalListing r = rentalListingRepository.findById(listingId).orElse(null);
        if (r == null) {
            return false;
        }
        r.setModerationStatus("approved");
        r.setModerationNote(null);
        r.setModeratedAt(Instant.now());
        r.setModeratedBy(adminId);
        rentalListingRepository.save(r);
        adminAuditService.log(adminId, "listing_approve", null, r.getOwnerId(), null, null,
                "{\"type\":\"rental\",\"id\":\"" + listingId + "\"}");
        return true;
    }

    @Transactional
    public boolean rejectRental(UUID adminId, UUID listingId, String reason) {
        RentalListing r = rentalListingRepository.findById(listingId).orElse(null);
        if (r == null) {
            return false;
        }
        r.setModerationStatus("rejected");
        r.setModerationNote(reason != null ? reason.trim() : "");
        r.setModeratedAt(Instant.now());
        r.setModeratedBy(adminId);
        rentalListingRepository.save(r);
        adminAuditService.log(adminId, "listing_reject", null, r.getOwnerId(), null, reason,
                "{\"type\":\"rental\",\"id\":\"" + listingId + "\"}");
        return true;
    }

    @Transactional
    public boolean hideRental(UUID adminId, UUID listingId, String reason) {
        RentalListing r = rentalListingRepository.findById(listingId).orElse(null);
        if (r == null) {
            return false;
        }
        r.setModerationStatus("hidden");
        r.setModerationNote(reason != null ? reason.trim() : "");
        r.setModeratedAt(Instant.now());
        r.setModeratedBy(adminId);
        rentalListingRepository.save(r);
        adminAuditService.log(adminId, "listing_hide", null, r.getOwnerId(), null, reason,
                "{\"type\":\"rental\",\"id\":\"" + listingId + "\"}");
        return true;
    }

    @Transactional
    public boolean approveTask(UUID adminId, UUID listingId) {
        TaskListing t = taskListingRepository.findById(listingId).orElse(null);
        if (t == null) {
            return false;
        }
        t.setModerationStatus("approved");
        t.setModerationNote(null);
        t.setModeratedAt(Instant.now());
        t.setModeratedBy(adminId);
        taskListingRepository.save(t);
        adminAuditService.log(adminId, "listing_approve", null, t.getCustomerId(), null, null,
                "{\"type\":\"task\",\"id\":\"" + listingId + "\"}");
        return true;
    }

    @Transactional
    public boolean rejectTask(UUID adminId, UUID listingId, String reason) {
        TaskListing t = taskListingRepository.findById(listingId).orElse(null);
        if (t == null) {
            return false;
        }
        t.setModerationStatus("rejected");
        t.setModerationNote(reason != null ? reason.trim() : "");
        t.setModeratedAt(Instant.now());
        t.setModeratedBy(adminId);
        taskListingRepository.save(t);
        adminAuditService.log(adminId, "listing_reject", null, t.getCustomerId(), null, reason,
                "{\"type\":\"task\",\"id\":\"" + listingId + "\"}");
        return true;
    }

    @Transactional
    public boolean hideTask(UUID adminId, UUID listingId, String reason) {
        TaskListing t = taskListingRepository.findById(listingId).orElse(null);
        if (t == null) {
            return false;
        }
        t.setModerationStatus("hidden");
        t.setModerationNote(reason != null ? reason.trim() : "");
        t.setModeratedAt(Instant.now());
        t.setModeratedBy(adminId);
        taskListingRepository.save(t);
        adminAuditService.log(adminId, "listing_hide", null, t.getCustomerId(), null, reason,
                "{\"type\":\"task\",\"id\":\"" + listingId + "\"}");
        return true;
    }

    private Map<String, Object> rentalSummary(RentalListing r) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", r.getId().toString());
        m.put("listing_type", "rental");
        m.put("title", r.getTitle());
        m.put("owner_id", r.getOwnerId().toString());
        m.put("listing_status", r.getListingStatus());
        m.put("moderation_status", r.getModerationStatus());
        m.put("price", r.getPricePerPeriod() != null ? r.getPricePerPeriod().toPlainString() : "0");
        m.put("created_at", r.getCreatedAt().toString());
        m.put("primary_image_url", RentalListingMapper.effectivePrimaryImageUrl(r));
        userRepository.findById(r.getOwnerId()).ifPresent(u -> m.put("owner_display_name", UserDisplayName.from(u)));
        return m;
    }

    private Map<String, Object> taskSummary(TaskListing t) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", t.getId().toString());
        m.put("listing_type", "task");
        m.put("title", firstLine(t.getDescription()));
        m.put("owner_id", t.getCustomerId().toString());
        m.put("listing_status", t.getListingStatus());
        m.put("moderation_status", t.getModerationStatus());
        m.put("price", t.getRewardAmount() != null ? t.getRewardAmount().toPlainString() : "0");
        m.put("created_at", t.getCreatedAt().toString());
        m.put("primary_image_url", TaskListingMapper.effectivePrimaryImageUrl(t));
        userRepository.findById(t.getCustomerId()).ifPresent(u -> m.put("owner_display_name", UserDisplayName.from(u)));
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
