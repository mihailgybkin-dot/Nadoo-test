package com.solvehelp.platform.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@Profile("dev")
public class StubEmailSender implements EmailSender {

    @Override
    public void sendVerificationCode(String toEmail, String code) {
        log.debug("Email stub: verification code sent to {}", toEmail);
    }

    @Override
    public void sendEmail(String toEmail, String subject, String text) {
        log.debug("Email stub: '{}' sent to {}", subject, toEmail);
    }

    @Override
    public void sendEmailWithPdf(String toEmail, String subject, String text, String filename, byte[] pdfBytes) {
        log.debug("Email stub: '{}' with pdf {} ({} bytes) sent to {}",
                subject, filename, pdfBytes != null ? pdfBytes.length : 0, toEmail);
    }
}
