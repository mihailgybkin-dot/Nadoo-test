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

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
    }
}
