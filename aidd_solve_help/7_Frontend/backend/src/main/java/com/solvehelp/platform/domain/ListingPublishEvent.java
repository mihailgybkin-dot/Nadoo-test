package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "listing_publish_events")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ListingPublishEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "listing_type", nullable = false, length = 20)
    private String listingType;

    @Column(name = "listing_id", nullable = false)
    private UUID listingId;

    @Column(name = "published_at", nullable = false)
    private Instant publishedAt;
}
