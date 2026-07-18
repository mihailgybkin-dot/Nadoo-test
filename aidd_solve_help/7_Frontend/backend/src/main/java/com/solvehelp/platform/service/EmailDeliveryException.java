package com.solvehelp.platform.service;

/** Не удалось доставить письмо (релей/SMTP). */
public class EmailDeliveryException extends RuntimeException {
    public EmailDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }

    public EmailDeliveryException(String message) {
        super(message);
    }
}
