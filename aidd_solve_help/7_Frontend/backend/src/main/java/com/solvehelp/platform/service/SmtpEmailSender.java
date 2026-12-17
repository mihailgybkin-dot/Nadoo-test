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

    private static final String LOGO_URL = "https://nadoo.ru/assets/apple-touch-icon.png";

    private final JavaMailSender mailSender;
    private final EmailProperties emailProperties;

    public void sendVerificationCode(String toEmail, String code) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(emailProperties.getFrom(), "Nadoo");
            helper.setTo(toEmail);
            helper.setSubject("Код подтверждения Nadoo");
            String plain = buildBody(code);
            helper.setText(plain, verificationHtml(code));
            mailSender.send(message);
            log.info("Verification email sent via SMTP to {}", maskEmail(toEmail));
        } catch (Exception e) {
            log.error("Failed to send verification email to {}", maskEmail(toEmail), e);
            throw new EmailDeliveryException("Не удалось отправить письмо на email. Попробуйте позже.", e);
        }
    }

    public void sendEmail(String toEmail, String subject, String text) {
        sendEmailWithPdf(toEmail, subject, text, null, null);
    }

    public void sendHtmlEmail(String toEmail, String subject, String plainText, String htmlBody) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(emailProperties.getFrom(), "Nadoo");
            helper.setTo(toEmail);
            helper.setSubject(subject);
            String plain = plainText != null ? plainText : "";
            String html = htmlBody != null && !htmlBody.isBlank() ? htmlBody : layoutHtml(toHtml(plain));
            helper.setText(plain, html);
            mailSender.send(message);
            log.info("HTML email '{}' sent via SMTP to {}", subject, maskEmail(toEmail));
        } catch (Exception e) {
            log.error("Failed to send HTML email '{}' to {}", subject, maskEmail(toEmail), e);
            throw new EmailDeliveryException("Не удалось отправить письмо на email. Попробуйте позже.", e);
        }
    }

    public void sendEmailWithPdf(String toEmail, String subject, String text, String filename, byte[] pdfBytes) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            boolean attachment = pdfBytes != null && pdfBytes.length > 0 && filename != null && !filename.isBlank();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(emailProperties.getFrom(), "Nadoo");
            helper.setTo(toEmail);
            helper.setSubject(subject);
            if (attachment) {
                // Плоский текст + PDF. HTML внутри multipart прятал вложение у части почтовых клиентов.
                helper.setText(text == null ? "" : text);
                helper.addAttachment(filename, new org.springframework.core.io.ByteArrayResource(pdfBytes), "application/pdf");
            } else {
                helper.setText(text == null ? "" : text, layoutHtml(toHtml(text)));
            }
            mailSender.send(message);
            log.info("Email '{}' sent via SMTP to {}", subject, maskEmail(toEmail));
        } catch (Exception e) {
            log.error("Failed to send email '{}' to {}", subject, maskEmail(toEmail), e);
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

    private static String verificationHtml(String code) {
        String safeCode = escape(code);
        String body = """
                Здравствуйте!<br><br>
                Ваш код подтверждения email:<br>
                <span style="display:inline-block;margin:12px 0;font-size:28px;letter-spacing:4px;font-weight:700;color:#04221c;">%s</span><br>
                Код действует 15 минут.<br><br>
                Если вы не регистрировались в Nadoo, проигнорируйте это письмо.<br><br>
                — Команда Nadoo
                """.formatted(safeCode);
        return layoutHtml(body);
    }

    private static String layoutHtml(String innerHtml) {
        return """
                <!DOCTYPE html>
                <html lang="ru">
                <body style="margin:0;padding:0;background:#f3f6f5;">
                <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="background:#f3f6f5;">
                  <tr><td align="center" style="padding:28px 16px;">
                    <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="max-width:480px;background:#ffffff;border-radius:20px;">
                      <tr><td align="center" style="padding:28px 24px 8px;">
                        <img src="%s" width="72" height="72" alt="Nadoo" style="display:block;border:0;border-radius:18px;width:72px;height:72px;">
                      </td></tr>
                      <tr><td style="padding:8px 28px 28px;font-family:Arial,sans-serif;font-size:16px;line-height:1.5;color:#16302c;">
                        %s
                      </td></tr>
                    </table>
                  </td></tr>
                </table>
                </body>
                </html>
                """.formatted(LOGO_URL, innerHtml);
    }

    private static String toHtml(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        return escape(text).replace("\r\n", "\n").replace("\n", "<br>");
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
