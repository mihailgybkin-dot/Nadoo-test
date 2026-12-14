package com.solvehelp.platform.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.staff")
@Getter
@Setter
public class StaffProperties {

    /** Адрес входа сотрудников (в письме-приглашении). */
    private String loginUrl = "https://783t1ys1.nadoo.ru";

    /** Срок действия одноразового пароля. */
    private int inviteTtlHours = 72;

    /** Неактивность, после которой сессия сотрудника заканчивается. Он же TTL access-токена. */
    private int sessionIdleHours = 12;

    /** Срок refresh-токена; фактически сессию раньше закрывает idle-таймаут. */
    private int refreshTtlDays = 7;

    /** Через сколько дней пароль считается устаревшим и требует смены. */
    private int passwordMaxAgeDays = 90;

    private int maxFailedLogins = 5;

    private int lockMinutes = 15;

    /**
     * Аварийный режим: пускать в /admin/** пользовательский JWT с ролью ADMIN/CEO.
     * По умолчанию выключено — админка открывается только staff-токеном.
     */
    private boolean allowUserAdminTokens = false;
}
