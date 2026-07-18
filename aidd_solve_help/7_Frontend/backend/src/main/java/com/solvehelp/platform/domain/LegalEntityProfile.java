package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "legal_entity_profiles")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LegalEntityProfile {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "company_name", nullable = false, length = 500)
    private String companyName;

    @Column(nullable = false, length = 12)
    private String inn;

    @Column(length = 15)
    private String ogrn;

    @Column(name = "legal_address", columnDefinition = "text")
    private String legalAddress;

    @Column(name = "signatory_title", length = 200)
    private String signatoryTitle;

    @Column(name = "signatory_name", length = 200)
    private String signatoryName;

    @Column(name = "documents_json", columnDefinition = "text")
    private String documentsJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
