package com.solvehelp.platform.config;

import com.solvehelp.platform.service.EmailDeliveryException;
import com.solvehelp.platform.service.EmailSender;
import com.solvehelp.platform.service.RelayEmailSender;
import com.solvehelp.platform.service.SmtpEmailSender;
import com.solvehelp.platform.service.UnconfiguredEmailSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.javamail.JavaMailSender;

@Slf4j
@Configuration
@Profile("!dev")
public class EmailSenderConfig {

    @Bean
    EmailSender emailSender(
            ObjectProvider<RelayEmailSender> relayProvider,
            ObjectProvider<JavaMailSender> mailSenderProvider,
            EmailProperties emailProperties) {
        RelayEmailSender relay = relayProvider.getIfAvailable();
        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        SmtpEmailSender smtp = mailSender != null ? new SmtpEmailSender(mailSender, emailProperties) : null;

        if (relay != null && smtp != null) {
            SmtpEmailSender smtpFinal = smtp;
            return new EmailSender() {
                @Override
                public void sendVerificationCode(String toEmail, String code) {
                    try {
                        // SMTP с AUTH (REG.RU) — надёжнее для Yandex, чем PHP mail()
                        smtpFinal.sendVerificationCode(toEmail, code);
                    } catch (EmailDeliveryException e) {
                        log.warn("SMTP failed, using email relay for {}", maskEmail(toEmail));
                        relay.sendVerificationCode(toEmail, code);
                    }
                }

                @Override
                public void sendEmail(String toEmail, String subject, String text) {
                    try {
                        smtpFinal.sendEmail(toEmail, subject, text);
                    } catch (EmailDeliveryException e) {
                        log.warn("SMTP failed, using email relay for {}: {}", maskEmail(toEmail),
                                e.getCause() != null ? e.getCause().toString() : e.getMessage());
                        relay.sendEmail(toEmail, subject, text);
                    }
                }

                @Override
                public void sendHtmlEmail(String toEmail, String subject, String plainText, String htmlBody) {
                    try {
                        smtpFinal.sendHtmlEmail(toEmail, subject, plainText, htmlBody);
                    } catch (EmailDeliveryException e) {
                        log.warn("SMTP HTML failed, using email relay for {}: {}", maskEmail(toEmail),
                                e.getCause() != null ? e.getCause().toString() : e.getMessage());
                        relay.sendHtmlEmail(toEmail, subject, plainText, htmlBody);
                    }
                }

                @Override
                public void sendEmailWithPdf(String toEmail, String subject, String text, String filename, byte[] pdfBytes) {
                    try {
                        smtpFinal.sendEmailWithPdf(toEmail, subject, text, filename, pdfBytes);
                    } catch (EmailDeliveryException e) {
                        log.warn("SMTP failed, using email relay for {}: {}", maskEmail(toEmail),
                                e.getCause() != null ? e.getCause().toString() : e.getMessage());
                        relay.sendEmailWithPdf(toEmail, subject, text, filename, pdfBytes);
                    }
                }
            };
        }
        if (relay != null) {
            return new EmailSender() {
                @Override
                public void sendVerificationCode(String toEmail, String code) {
                    relay.sendVerificationCode(toEmail, code);
                }

                @Override
                public void sendEmail(String toEmail, String subject, String text) {
                    relay.sendEmail(toEmail, subject, text);
                }

                @Override
                public void sendHtmlEmail(String toEmail, String subject, String plainText, String htmlBody) {
                    relay.sendHtmlEmail(toEmail, subject, plainText, htmlBody);
                }

                @Override
                public void sendEmailWithPdf(String toEmail, String subject, String text, String filename, byte[] pdfBytes) {
                    relay.sendEmailWithPdf(toEmail, subject, text, filename, pdfBytes);
                }
            };
        }
        if (smtp != null) {
            SmtpEmailSender smtpFinal = smtp;
            return new EmailSender() {
                @Override
                public void sendVerificationCode(String toEmail, String code) {
                    smtpFinal.sendVerificationCode(toEmail, code);
                }

                @Override
                public void sendEmail(String toEmail, String subject, String text) {
                    smtpFinal.sendEmail(toEmail, subject, text);
                }

                @Override
                public void sendHtmlEmail(String toEmail, String subject, String plainText, String htmlBody) {
                    smtpFinal.sendHtmlEmail(toEmail, subject, plainText, htmlBody);
                }

                @Override
                public void sendEmailWithPdf(String toEmail, String subject, String text, String filename, byte[] pdfBytes) {
                    smtpFinal.sendEmailWithPdf(toEmail, subject, text, filename, pdfBytes);
                }
            };
        }
        return new UnconfiguredEmailSender();
    }

    private static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
