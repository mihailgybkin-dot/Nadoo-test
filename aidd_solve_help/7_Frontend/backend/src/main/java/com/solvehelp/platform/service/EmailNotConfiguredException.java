package com.solvehelp.platform.service;

/** SMTP/email-провайдер не подключён (prod без env). */
public class EmailNotConfiguredException extends RuntimeException {
    public EmailNotConfiguredException() {
        super("Email-сервис не настроен");
    }
}
