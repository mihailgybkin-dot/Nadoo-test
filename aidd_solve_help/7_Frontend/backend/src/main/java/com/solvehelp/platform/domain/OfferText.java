package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "offer_texts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OfferText {

    @Id
    @Column(name = "version", length = 50)
    private String version;

    @Column(name = "text", nullable = false, columnDefinition = "text")
    private String text;
}
