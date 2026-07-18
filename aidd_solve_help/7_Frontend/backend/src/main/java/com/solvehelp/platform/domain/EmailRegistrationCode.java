package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "email_registration_codes")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmailRegistrationCode {

    @Id
    @Column(length = 255)
    private String email;

    @Column(nullable = false, length = 10)
    private String code;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "first_name", length = 100)
    private String firstName;

    @Column(name = "last_name", length = 100)
    private String lastName;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(name = "is_child")
    private Boolean isChild;

    /** REGISTER | LOGIN | RESET */
    @Column(nullable = false, length = 32)
    @Builder.Default
    private String purpose = "REGISTER";

    /** Временный хеш пароля до подтверждения регистрации. */
    @Column(name = "password_hash", length = 255)
    private String passwordHash;
}
