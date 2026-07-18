package com.solvehelp.platform.web;

import com.solvehelp.platform.service.EmailDeliveryException;
import com.solvehelp.platform.service.EmailNotConfiguredException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(EmailDeliveryException.class)
    public ResponseEntity<Map<String, String>> emailDelivery(EmailDeliveryException e) {
        return ResponseEntity.status(503).body(Map.of(
                "message", e.getMessage() != null ? e.getMessage() : "Не удалось отправить письмо на email"));
    }

    @ExceptionHandler(EmailNotConfiguredException.class)
    public ResponseEntity<Map<String, String>> emailNotConfigured(EmailNotConfiguredException e) {
        return ResponseEntity.status(503).body(Map.of(
                "message", "Сервис отправки email не настроен"));
    }
}
