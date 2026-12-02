package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "rental_listings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RentalListing {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_id", nullable = false)
    private UUID ownerId;

    @Column(nullable = false, length = 500)
    private String title;

    @Column(columnDefinition = "text")
    private String description;

    @Column(length = 2000)
    private String address;

    @Column(name = "primary_image_url", columnDefinition = "text")
    private String primaryImageUrl;

    /** JSON-массив строк (data URL / https) — дублирует тело create; для превью, если primary_image_url пуст. */
    @Column(name = "media_urls", columnDefinition = "text")
    private String mediaUrlsJson;

    @Column(nullable = false, precision = 10, scale = 7)
    private BigDecimal latitude;

    @Column(nullable = false, precision = 10, scale = 7)
    private BigDecimal longitude;

    @Column(name = "price_per_period", nullable = false, precision = 12, scale = 2)
    private BigDecimal pricePerPeriod;

    /** pending | approved | rejected | hidden */
    @Column(name = "moderation_status", nullable = false, length = 32)
    @Builder.Default
    private String moderationStatus = "approved";

    @Column(name = "moderation_note", length = 500)
    private String moderationNote;

    @Column(name = "moderated_at")
    private Instant moderatedAt;

    @Column(name = "moderated_by")
    private UUID moderatedBy;

    /** open — в каталоге; active — бронь/аренда (скрыто с главной); archived — завершено/снято. */
    @Column(name = "listing_status", nullable = false, length = 32)
    @Builder.Default
    private String listingStatus = "open";

    /** cancelled — снято владельцем */
    @Column(name = "archived_reason", length = 32)
    private String archivedReason;

    /** Скрыто из «Мои аренды» после второго нажатия «удалить» по архивному объявлению (как у заданий). */
    @Column(name = "hidden_from_owner_list", nullable = false)
    @Builder.Default
    private boolean hiddenFromOwnerList = false;

    /** Сколько раз объявление открыли. Свой просмотр владелец не увеличивает. */
    @Column(name = "view_count", nullable = false)
    @Builder.Default
    private long viewCount = 0;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
    }
}
