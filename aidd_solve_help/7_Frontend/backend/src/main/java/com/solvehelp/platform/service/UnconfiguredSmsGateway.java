package com.solvehelp.platform.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!dev")
@ConditionalOnExpression("${app.sms.enabled:false} == false && ${app.sms.stub-mode:false} == false")
@ConditionalOnMissingBean(SmsRuGateway.class)
public class UnconfiguredSmsGateway implements SmsGateway {

    @Override
    public void sendCode(String phone, String code) {
        throw new SmsNotConfiguredException();
    }
}
