package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_payment_methods")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserPaymentMethod {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, length = 32)
    @Builder.Default
    private String provider = "yookassa";

    @Column(name = "payment_method_id", nullable = false, length = 64)
    private String paymentMethodId;

    @Column(name = "card_last4", length = 4)
    private String cardLast4;

    @Column(name = "card_type", length = 32)
    private String cardType;

    /** Токен карты Best2Pay для списания без повторного ввода реквизитов. */
    @Column(name = "card_token", length = 128)
    private String cardToken;

    @Column(length = 64)
    private String title;

    @Column(name = "is_primary", nullable = false)
    @Builder.Default
    private boolean primary = false;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
