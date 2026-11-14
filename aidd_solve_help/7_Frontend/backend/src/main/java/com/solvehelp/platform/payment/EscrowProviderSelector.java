package com.solvehelp.platform.payment;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Выбор провайдера эскроу по app.escrow.provider: sber | modulbank | paygine.
 */
@Component
@RequiredArgsConstructor
public class EscrowProviderSelector {

    private final EscrowPaymentProperties properties;
    private final SberNominalEscrowProvider sberProvider;
    private final ModulbankNominalEscrowProvider modulbankProvider;
    private final PaygineKubyshkaEscrowProvider paygineProvider;

    public EscrowPaymentProvider active() {
        String p = properties.provider() == null ? "sber" : properties.provider().trim().toLowerCase();
        return switch (p) {
            case "modulbank" -> modulbankProvider;
            case "paygine", "best2pay", "kubyshka" -> paygineProvider;
            default -> sberProvider;
        };
    }
}
