package com.solvehelp.platform.service.staff;

import lombok.Getter;
import org.springframework.http.HttpStatus;

import java.util.Map;

/** Ошибка staff-операции с HTTP-статусом и машинным кодом для фронта. */
@Getter
public class StaffAccessException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    /** Доп. поля ответа (например, карточка уже существующего сотрудника). */
    private final Map<String, Object> extra;

    public StaffAccessException(HttpStatus status, String code, String message) {
        this(status, code, message, Map.of());
    }

    public StaffAccessException(HttpStatus status, String code, String message, Map<String, Object> extra) {
        super(message);
        this.status = status;
        this.code = code;
        this.extra = extra != null ? extra : Map.of();
    }
}
