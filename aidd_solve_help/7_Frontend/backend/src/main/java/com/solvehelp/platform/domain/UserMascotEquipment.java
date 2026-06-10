package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;

@Entity
@Table(name = "user_mascot_equipment")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@IdClass(MascotEquipmentPk.class)
public class UserMascotEquipment {

    @Id
    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Id
    @Column(nullable = false, length = 20)
    private String slot;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;
}
