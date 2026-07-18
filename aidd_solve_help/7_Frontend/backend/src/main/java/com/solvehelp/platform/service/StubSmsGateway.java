package com.solvehelp.platform.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Тестовый режим: фиксированный код из app.sms.stub-code, SMS не отправляется. */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.sms.stub-mode", havingValue = "true")
public class StubSmsGateway implements SmsGateway {

    @Override
    public void sendCode(String phone, String code) {
        log.info("SMS stub (no provider): code for {}", maskPhone(phone));
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.length() < 4) {
            return "***";
        }
        return phone.substring(0, Math.min(4, phone.length())) + "***";
    }
}
