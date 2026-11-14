package com.solvehelp.platform.web.listings;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.util.RentalDescriptionMeta;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class RentalListingMapper {

    private static final ObjectMapper OM = new ObjectMapper();

    private RentalListingMapper() {
    }

    /**
     * Превью: primary_image_url в БД, иначе первое изображение из сохранённого JSON media_urls.
     */
    public static String effectivePrimaryImageUrl(RentalListing r) {
        String p = r.getPrimaryImageUrl();
        if (p != null && !p.isBlank()) {
            return p.trim();
        }
        String json = r.getMediaUrlsJson();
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

    public static List<String> mediaUrlsList(RentalListing r) {
        String json = r.getMediaUrlsJson();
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

    public static Map<String, Object> toMap(RentalListing r, boolean includeOwner) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", r.getId().toString());
        if (includeOwner) {
            m.put("owner_id", r.getOwnerId().toString());
        }
        m.put("title", r.getTitle());
        m.put("latitude", r.getLatitude());
        m.put("longitude", r.getLongitude());
        m.put("price_per_period", r.getPricePerPeriod());
        m.put("created_at", r.getCreatedAt().toString());
        if (r.getDescription() != null && !r.getDescription().isBlank()) {
            m.put("description", r.getDescription());
            if (RentalDescriptionMeta.hasDepositLine(r.getDescription())) {
                m.put("deposit_amount", RentalDescriptionMeta.depositRub(r.getDescription()).toPlainString());
            }
            m.put("cash_deposit_allowed", RentalDescriptionMeta.cashDepositAllowed(r.getDescription()));
            m.put("meetup_extra_docs", RentalDescriptionMeta.meetupExtraDocs(r.getDescription()));
            String meetupNote = RentalDescriptionMeta.meetupExtraDocsNote(r.getDescription());
            if (meetupNote != null && !meetupNote.isBlank()) {
                m.put("meetup_extra_docs_note", meetupNote);
            }
        }
        if (r.getAddress() != null && !r.getAddress().isBlank()) {
            m.put("address", r.getAddress());
        }
        String preview = effectivePrimaryImageUrl(r);
        m.put("primary_image_url", preview);
        if (includeOwner) {
        m.put("media_urls", mediaUrlsList(r));
        } else {
            m.put("media_urls", preview != null && !preview.isBlank()
                    ? List.of(preview) : Collections.emptyList());
        }
        m.put("view_count", r.getViewCount());
        m.put("listing_status", r.getListingStatus() != null ? r.getListingStatus() : "open");
        m.put("moderation_status", r.getModerationStatus() != null ? r.getModerationStatus() : "approved");
        if (r.getModerationNote() != null && !r.getModerationNote().isBlank()) {
            m.put("moderation_note", r.getModerationNote());
        }
        if (r.getArchivedReason() != null && !r.getArchivedReason().isBlank()) {
            m.put("archived_reason", r.getArchivedReason());
        }
        return m;
    }
}
