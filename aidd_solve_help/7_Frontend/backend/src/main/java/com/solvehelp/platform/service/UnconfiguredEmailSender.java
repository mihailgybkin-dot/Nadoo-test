package com.solvehelp.platform.service;

public class UnconfiguredEmailSender implements EmailSender {

    @Override
    public void sendVerificationCode(String toEmail, String code) {
        throw new EmailNotConfiguredException();
    }
}
