package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "user_discipline_state")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@IdClass(UserDisciplineState.Pk.class)
public class UserDisciplineState {

    public static final String SCALE_TASK = "task";
    public static final String SCALE_RENTAL = "rental";

    @Id
    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Id
    @Column(name = "scale", nullable = false, length = 16)
    private String scale;

    /** YYYY-MM in Europe/Moscow. */
    @Column(name = "month_ym", nullable = false, length = 7)
    private String monthYm;

    @Column(name = "month_count", nullable = false)
    @Builder.Default
    private int monthCount = 0;

    @Column(name = "blocked_until")
    private Instant blockedUntil;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Pk implements Serializable {
        private UUID userId;
        private String scale;

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Pk pk)) return false;
            return Objects.equals(userId, pk.userId) && Objects.equals(scale, pk.scale);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, scale);
        }
    }
}
