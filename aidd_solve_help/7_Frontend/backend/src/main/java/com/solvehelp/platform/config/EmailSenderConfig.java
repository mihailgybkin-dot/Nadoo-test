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
            return (toEmail, code) -> {
                try {
                    relay.sendVerificationCode(toEmail, code);
                } catch (EmailDeliveryException e) {
                    log.warn("Email relay failed, using SMTP fallback for {}", maskEmail(toEmail));
                    smtp.sendVerificationCode(toEmail, code);
                }
            };
        }
        if (relay != null) {
            return relay::sendVerificationCode;
        }
        if (smtp != null) {
            return smtp::sendVerificationCode;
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
