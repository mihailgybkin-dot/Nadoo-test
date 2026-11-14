package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;

@Entity
@Table(name = "notification_settings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NotificationSettings {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "push_enabled")
    private Boolean pushEnabled;

    /** @deprecated Telegram removed from product; column retained for DB compatibility. */
    @Column(name = "telegram_enabled")
    private Boolean telegramEnabled;

    /** @deprecated Telegram removed from product; column retained for DB compatibility. */
    @Column(name = "telegram_chat_id", length = 100)
    private String telegramChatId;
}
