package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "child_tasks")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChildTask {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "parent_id", nullable = false)
    private UUID parentId;

    @Column(name = "child_id", nullable = false)
    private UUID childId;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Column(name = "reward_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal rewardAmount;

    @Column(nullable = false, length = 30)
    private String status;

    @Column(name = "response_body", columnDefinition = "text")
    private String responseBody;

    @Column(name = "response_voice_url", length = 500)
    private String responseVoiceUrl;

    /** JSON-массив URL вложений к заданию (фото/видео), задаёт родитель. */
    @Column(name = "task_media_json", columnDefinition = "text")
    private String taskMediaJson;

    /** JSON-массив URL подтверждения выполнения (фото/видео), задаёт ребёнок. */
    @Column(name = "response_media_json", columnDefinition = "text")
    private String responseMediaJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "declined_at")
    private Instant declinedAt;

    /** Сделка Кубышки, в которой лежит гарант награды. */
    @Column(name = "deal_id")
    private UUID dealId;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
        if (status == null) status = "pending";
    }
}
