package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "security_events")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SecurityEvent {

    public static final String STATUS_NEW = "new";
    public static final String STATUS_SEEN = "seen";
    public static final String STATUS_RESOLVED = "resolved";

    public static final String SEVERITY_INFO = "info";
    public static final String SEVERITY_WARN = "warn";
    public static final String SEVERITY_CRITICAL = "critical";

    public static final String TYPE_AUTH_FAILURE = "auth_failure";
    public static final String TYPE_AUTH_LOCKOUT = "auth_lockout";
    public static final String TYPE_RATE_LIMIT = "rate_limit";
    public static final String TYPE_ADMIN_ACTION = "admin_action";
    public static final String TYPE_ADMIN_PROBE = "admin_probe";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 20)
    @Builder.Default
    private String status = STATUS_NEW;

    @Column(nullable = false, length = 20)
    @Builder.Default
    private String severity = SEVERITY_WARN;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, length = 1000)
    private String message;

    @Column(name = "source_path", length = 200)
    private String sourcePath;

    @Column(name = "ip_address", length = 64)
    private String ipAddress;

    @Column(name = "user_agent", length = 500)
    private String userAgent;

    @Column(name = "target_login", length = 200)
    private String targetLogin;

    @Column(name = "user_id")
    private UUID userId;

    @Column(nullable = false, length = 64)
    private String fingerprint;

    @Column(name = "occurrence_count", nullable = false)
    @Builder.Default
    private int occurrenceCount = 1;

    @Column(name = "details_json", columnDefinition = "TEXT")
    private String detailsJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolved_by_admin_id")
    private UUID resolvedByAdminId;

    @Column(name = "resolution_note", columnDefinition = "TEXT")
    private String resolutionNote;

    @PrePersist
    public void prePersist() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
        if (status == null) {
            status = STATUS_NEW;
        }
        if (severity == null) {
            severity = SEVERITY_WARN;
        }
        if (occurrenceCount < 1) {
            occurrenceCount = 1;
        }
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = Instant.now();
    }
}
