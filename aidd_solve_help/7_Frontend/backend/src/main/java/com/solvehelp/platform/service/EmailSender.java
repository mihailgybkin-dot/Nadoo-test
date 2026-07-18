package com.solvehelp.platform.service;

/**
 * Отправка email (верификация и т.п.).
 * TODO(owner): подключить SMTP — заполнить env SMTP_HOST, SMTP_PORT, SMTP_USER, SMTP_PASSWORD, SMTP_FROM.
 */
public interface EmailSender {

    void sendVerificationCode(String toEmail, String code);
}
