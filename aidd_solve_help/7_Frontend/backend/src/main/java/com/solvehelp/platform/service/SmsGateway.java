package com.solvehelp.platform.service;

/**
 * Отправка SMS-кодов регистрации.
 * Prod: SMS.ru — env SMS_ENABLED=true, SMS_API_KEY (опционально SMS_API_URL, SMS_SENDER).
 */
public interface SmsGateway {

    void sendCode(String phone, String code);
}
