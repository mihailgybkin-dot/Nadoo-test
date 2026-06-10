package com.solvehelp.platform.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@ConditionalOnProperty(name = "app.sms.enabled", havingValue = "true", matchIfMissing = true)
public class StubSmsGateway implements SmsGateway {

    @Override
    public void sendCode(String phone, String code) {
        log.info("SMS stub: sending code {} to {}", code, phone);
    }
}
