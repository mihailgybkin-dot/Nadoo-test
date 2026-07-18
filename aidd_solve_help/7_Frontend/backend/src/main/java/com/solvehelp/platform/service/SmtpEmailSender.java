package com.solvehelp.platform.service;

import com.solvehelp.platform.config.EmailProperties;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

@Slf4j
@RequiredArgsConstructor
public class SmtpEmailSender {

    private final JavaMailSender mailSender;
    private final EmailProperties emailProperties;

    public void sendVerificationCode(String toEmail, String code) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(emailProperties.getFrom(), "Nadoo");
            helper.setTo(toEmail);
            helper.setSubject("Код подтверждения Nadoo");
            helper.setText(buildBody(code), false);
            mailSender.send(message);
            log.info("Verification email sent via SMTP to {}", maskEmail(toEmail));
        } catch (Exception e) {
            log.error("Failed to send verification email to {}", maskEmail(toEmail), e);
            throw new EmailDeliveryException("Не удалось отправить письмо на email. Попробуйте позже.", e);
        }
    }

    private static String buildBody(String code) {
        return """
                Здравствуйте!

                Ваш код подтверждения email: %s

                Код действует 15 минут.

                Если вы не регистрировались в Nadoo, проигнорируйте это письмо.

                — Команда Nadoo
                https://nadoo.ru
                """.formatted(code);
    }

    private static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
