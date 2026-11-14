package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "task_listings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TaskListing {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Column(nullable = false, precision = 10, scale = 7)
    private BigDecimal latitude;

    @Column(nullable = false, precision = 10, scale = 7)
    private BigDecimal longitude;

    @Column(name = "reward_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal rewardAmount;

    @Column(name = "child_friendly", nullable = false)
    @Builder.Default
    private boolean childFriendly = false;

    @Column(name = "min_age")
    private Short minAge;

    @Column(name = "primary_image_url", columnDefinition = "text")
    private String primaryImageUrl;

    /** JSON-массив URL (загрузки /v1/uploads/…, data URL изображений и т.д.). */
    @Column(name = "media_urls", columnDefinition = "text")
    private String mediaUrlsJson;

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

    /** open — ждёт откликов; pending_selection — режим выбора, есть отклики, исполнитель не выбран; active — в работе; archived — завершено или отменено. */
    @Column(name = "listing_status", nullable = false, length = 32)
    @Builder.Default
    private String listingStatus = "open";

    /** completed | cancelled — только при listing_status = archived */
    @Column(name = "archived_reason", length = 32)
    private String archivedReason;

    /** Заказчик скрыл карточку завершённого объявления из списка «Мои задания». */
    @Column(name = "hidden_from_owner_list", nullable = false)
    @Builder.Default
    private boolean hiddenFromOwnerList = false;

    /** Сколько раз объявление открыли. Свой просмотр заказчик не увеличивает. */
    @Column(name = "view_count", nullable = false)
    @Builder.Default
    private long viewCount = 0;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Срок выполнения (дедлайн), если задан при создании объявления. */
    @Column(name = "due_at")
    private Instant dueAt;

    /**
     * Режим «выбор исполнителя»: до какого момента заказчик должен выбрать исполнителя;
     * после истечения — первый откликнувшийся назначается автоматически.
     */
    @Column(name = "executor_selection_deadline_at")
    private Instant executorSelectionDeadlineAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
    }
}
