package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

/**
 * Бенефициар номинального счёта Сбера (исполнитель / арендодатель).
 * Статусы: pending | activated | error
 */
@Entity
@Table(name = "user_beneficiary")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserBeneficiary {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "sber_beneficiary_id", nullable = false, length = 64)
    private String sberBeneficiaryId;

    /** pending | activated | error */
    @Column(nullable = false, length = 32)
    private String status;

    /** INDIVIDUAL | IP | LEGAL */
    @Column(name = "beneficiary_type", nullable = false, length = 16)
    private String beneficiaryType;

    @Column(nullable = false, length = 12)
    private String inn;

    @Column(name = "last_name", length = 100)
    private String lastName;

    @Column(name = "first_name", length = 100)
    private String firstName;

    @Column(name = "middle_name", length = 100)
    private String middleName;

    @Column(length = 20)
    private String phone;

    @Column(length = 255)
    private String email;

    /** account | card | sbp */
    @Column(name = "payout_type", length = 8)
    private String payoutType;

    @Column(name = "account_number", length = 20)
    private String accountNumber;

    @Column(name = "bank_bic", length = 9)
    private String bankBic;

    /** Корр. счёт банка (Приложение 2 к договору номинального счёта). */
    @Column(name = "bank_corr_account", length = 20)
    private String bankCorrAccount;

    /** Наименование банка (Приложение 2). */
    @Column(name = "bank_name", length = 255)
    private String bankName;

    @Column(name = "payout_destination", length = 64)
    private String payoutDestination;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "activated_at")
    private Instant activatedAt;

    @Column(name = "updated_at")
    private Instant updatedAt;
}
