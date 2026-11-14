package com.solvehelp.platform.web.listings;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.solvehelp.platform.domain.TaskListing;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class TaskListingMapper {

    private static final ObjectMapper OM = new ObjectMapper();

    private TaskListingMapper() {
    }

    public static String effectivePrimaryImageUrl(TaskListing t) {
        String p = t.getPrimaryImageUrl();
        if (p != null && !p.isBlank()) {
            return p.trim();
        }
        String json = t.getMediaUrlsJson();
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Object o = OM.readValue(json, Object.class);
            return MediaUrlsParse.firstImageDataOrUrl(o);
        } catch (Exception e) {
            return MediaUrlsParse.firstImageDataOrUrl(json);
        }
    }

    public static List<String> mediaUrlsList(TaskListing t) {
        String json = t.getMediaUrlsJson();
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            List<String> list = OM.readValue(json, new TypeReference<List<String>>() { });
            return list != null ? list : Collections.emptyList();
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public static Map<String, Object> toBriefMap(TaskListing t) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", t.getId().toString());
        m.put("description", t.getDescription());
        m.put("latitude", t.getLatitude());
        m.put("longitude", t.getLongitude());
        m.put("reward_amount", t.getRewardAmount());
        m.put("child_friendly", t.isChildFriendly());
        m.put("min_age", t.getMinAge());
        m.put("due_at", t.getDueAt() != null ? t.getDueAt().toString() : null);
        String preview = effectivePrimaryImageUrl(t);
        m.put("primary_image_url", preview);
        m.put("media_urls", preview != null && !preview.isBlank()
                ? List.of(preview) : Collections.emptyList());
        m.put("customer_id", t.getCustomerId().toString());
        m.put("view_count", t.getViewCount());
        m.put("listing_status", t.getListingStatus() != null ? t.getListingStatus() : "open");
        m.put("moderation_status", t.getModerationStatus() != null ? t.getModerationStatus() : "approved");
        if (t.getModerationNote() != null && !t.getModerationNote().isBlank()) {
            m.put("moderation_note", t.getModerationNote());
        }
        m.put("executor_selection_deadline_at",
                t.getExecutorSelectionDeadlineAt() != null ? t.getExecutorSelectionDeadlineAt().toString() : null);
        return m;
    }

    public static Map<String, Object> toDetailMap(TaskListing t) {
        Map<String, Object> m = new HashMap<>(toBriefMap(t));
        m.put("customer_id", t.getCustomerId().toString());
        m.put("created_at", t.getCreatedAt().toString());
        m.put("media_urls", mediaUrlsList(t));
        m.put("listing_status", t.getListingStatus() != null ? t.getListingStatus() : "open");
        m.put("archived_reason", t.getArchivedReason() != null ? t.getArchivedReason() : "");
        m.put("executor_selection_deadline_at",
                t.getExecutorSelectionDeadlineAt() != null ? t.getExecutorSelectionDeadlineAt().toString() : null);
        return m;
    }
}
