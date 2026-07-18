package com.solvehelp.platform.service;

/** SMS-провайдер не подключён (prod без env SMS_*). */
public class SmsNotConfiguredException extends RuntimeException {
    public SmsNotConfiguredException() {
        super("SMS-сервис не настроен");
    }
}
