package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "verification_documents")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VerificationDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    /** One path, or up to 3 absolute paths separated by newline. */
    @Column(name = "file_path", nullable = false, length = 2000)
    private String filePath;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "reject_reason", length = 500)
    private String rejectReason;

    @Column(name = "confirmed_last_name", length = 100)
    private String confirmedLastName;

    @Column(name = "confirmed_first_name", length = 100)
    private String confirmedFirstName;

    @Column(name = "confirmed_middle_name", length = 100)
    private String confirmedMiddleName;

    @Column(name = "passport_series", length = 4)
    private String passportSeries;

    @Column(name = "passport_number", length = 6)
    private String passportNumber;

    /** Скан удаляется не сразу: сутки на исправление опечатки. */
    @Column(name = "files_purge_at")
    private Instant filesPurgeAt;

    @Column(name = "files_purged_at")
    private Instant filesPurgedAt;
}
