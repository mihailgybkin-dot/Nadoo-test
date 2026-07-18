package com.solvehelp.platform.payment;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Выбор провайдера номинального эскроу по app.escrow.provider.
 */
@Component
@RequiredArgsConstructor
public class EscrowProviderSelector {

    private final EscrowPaymentProperties properties;
    private final SberNominalEscrowProvider sberProvider;
    private final ModulbankNominalEscrowProvider modulbankProvider;

    public EscrowPaymentProvider active() {
        if ("modulbank".equalsIgnoreCase(properties.provider())) {
            return modulbankProvider;
        }
        return sberProvider;
    }
}
