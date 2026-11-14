package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "deal_chats")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DealChat {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "rental_listing_id")
    private UUID rentalListingId;

    @Column(name = "task_listing_id")
    private UUID taskListingId;

    /** Исполнитель/откликнувшийся (для заданий — вторая сторона чата с заказчиком). */
    @Column(name = "responder_id")
    private UUID responderId;

    /** Семейный чат: родитель и привязанный ребёнок (без task/rental listing). */
    @Column(name = "family_parent_id")
    private UUID familyParentId;

    @Column(name = "family_child_id")
    private UUID familyChildId;

    /** Общий чат user ↔ поддержка (без сделки). */
    @Column(name = "support_requester_id")
    private UUID supportRequesterId;

    @Column(name = "support_needed", nullable = false)
    @Builder.Default
    private boolean supportNeeded = false;

    @Column(name = "support_joined_at")
    private Instant supportJoinedAt;

    @Column(name = "ai_assisted", nullable = false)
    @Builder.Default
    private boolean aiAssisted = false;

    @Column(name = "linked_deal_id")
    private UUID linkedDealId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
    }
}
