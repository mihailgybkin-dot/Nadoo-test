package com.solvehelp.platform.service;

/**
 * Абстракция отправки email (код подтверждения, служебные письма: акты и т.п.).
 * Продакшен: HTTPS-релей на REG.RU, запасной вариант — прямой SMTP.
 */
public interface EmailSender {

    void sendVerificationCode(String toEmail, String code);

    /** Произвольное текстовое письмо (например, акт приёма-передачи). */
    void sendEmail(String toEmail, String subject, String text);

    /** Письмо с готовым HTML (plain — запасной вариант для клиентов без HTML). */
    default void sendHtmlEmail(String toEmail, String subject, String plainText, String htmlBody) {
        sendEmail(toEmail, subject, plainText);
    }

    /** То же письмо с PDF-вложением. По умолчанию уходит без вложения. */
    default void sendEmailWithPdf(String toEmail, String subject, String text, String filename, byte[] pdfBytes) {
        sendEmail(toEmail, subject, text);
    }
}
