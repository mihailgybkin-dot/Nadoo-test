package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;

@Entity
@Table(name = "nado_market_items")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NadoMarketItem {

    @Id
    private UUID id;

    @Column(nullable = false, unique = true, length = 64)
    private String code;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 20)
    private String slot;

    /** female, male, any */
    @Column(nullable = false, length = 10)
    private String gender;

    /** fox, bunny, bear, … — вещи только для выбранного героя */
    @Column(length = 20)
    private String mascot;

    @Column(name = "price_nadliks", nullable = false)
    private Integer priceNadliks;

    @Column(name = "sort_order", nullable = false)
    @Builder.Default
    private Integer sortOrder = 0;
}
