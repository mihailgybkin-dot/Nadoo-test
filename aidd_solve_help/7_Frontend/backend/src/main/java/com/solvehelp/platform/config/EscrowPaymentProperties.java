package com.solvehelp.platform.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Номинальный счёт (Сбер «Безопасные сделки»).
 * Приём платежей — ЮKassa; hold/settle/refund — API Сбера.
 * Схема по умолчанию: beneficiary-customer (Бенефициар—Заказчик).
 */
@Component
public class EscrowPaymentProperties {

    @Value("${app.escrow.enabled:true}")
    private boolean enabled;

    @Value("${app.escrow.provider:sber}")
    private String provider;

    @Value("${app.escrow.stub-enabled:false}")
    private boolean stubEnabled;

    /** Схема: customer | executor (Бенефициар-заказчик | Бенефициар-исполнитель). */
    @Value("${app.escrow.sber.scheme:customer}")
    private String sberScheme;

    @Value("${app.escrow.sber.api-url:https://iftfintech.testsbi.sberbank.ru:9443}")
    private String sberApiUrl;

    @Value("${app.escrow.sber.token-url:https://iftfintech.testsbi.sberbank.ru:9443/ic/sso/api/v2/oauth/token}")
    private String sberTokenUrl;

    @Value("${app.escrow.sber.client-id:}")
    private String sberClientId;

    @Value("${app.escrow.sber.client-secret:}")
    private String sberClientSecret;

    @Value("${app.escrow.sber.scope:openid NOMINAL_ACCOUNTS}")
    private String sberScope;

    @Value("${app.escrow.sber.nominal-account-id:}")
    private String sberNominalAccountId;

    /** Р/с ИП для комиссии (FEE-транзакции Сбера). */
    @Value("${app.escrow.sber.ip-account-number:}")
    private String sberIpAccountNumber;

    @Value("${app.escrow.sber.ip-bank-bic:}")
    private String sberIpBankBic;

    /** Bootstrap access token из кабинета (пока нет полного OAuth code flow). */
    @Value("${app.escrow.sber.access-token:}")
    private String sberAccessToken;

    @Value("${app.escrow.sber.refresh-token:}")
    private String sberRefreshToken;

    @Value("${app.escrow.sber.access-token-ttl-seconds:3300}")
    private long sberAccessTokenTtlSeconds;

    /** Путь к PKCS#12 (УКЭП / TLS client cert). */
    @Value("${app.escrow.sber.cert-path:}")
    private String sberCertPath;

    @Value("${app.escrow.sber.cert-password:}")
    private String sberCertPassword;

    @Value("${app.escrow.sber.cert-alias:}")
    private String sberCertAlias;

    @Value("${app.escrow.sber.cert-thumbprint:}")
    private String sberCertThumbprint;

    /**
     * Команда CryptoPro для detached-подписи.
     * Плейсхолдеры: {content} {signature} {thumbprint}
     * Пример: /opt/cprocsp/bin/cryptcp -sign -thumbprint {thumbprint} -detached {content}
     */
    @Value("${app.escrow.sber.sign-command:}")
    private String sberSignCommand;

    /**
     * HTTP sign-agent (Рутокен на Windows-ПК): POST raw content, ответ JSON {signature}.
     * Пример: http://host.docker.internal:18080/sign
     */
    @Value("${app.escrow.sber.sign-url:}")
    private String sberSignUrl;

    @Value("${app.escrow.sber.sign-secret:}")
    private String sberSignSecret;

    @Value("${app.escrow.sber.api-prefix:/fintech/api/v1}")
    private String sberApiPrefix;

    // Legacy Modulbank (не используется при provider=sber)
    @Value("${app.escrow.modulbank.api-url:}")
    private String modulbankApiUrl;

    @Value("${app.escrow.modulbank.api-key:}")
    private String modulbankApiKey;

    @Value("${app.escrow.modulbank.account-id:}")
    private String modulbankAccountId;

    public boolean enabled() {
        return enabled;
    }

    public String provider() {
        return provider;
    }

    public boolean stubEnabled() {
        return stubEnabled;
    }

    public String sberScheme() {
        return sberScheme == null || sberScheme.isBlank() ? "customer" : sberScheme.trim().toLowerCase();
    }

    public boolean isCustomerScheme() {
        return !"executor".equals(sberScheme());
    }

    public String sberApiUrl() {
        return sberApiUrl;
    }

    public String sberTokenUrl() {
        return sberTokenUrl;
    }

    public String sberClientId() {
        return sberClientId;
    }

    public String sberClientSecret() {
        return sberClientSecret;
    }

    public String sberScope() {
        return sberScope;
    }

    public String sberNominalAccountId() {
        return sberNominalAccountId;
    }

    public String sberIpAccountNumber() {
        return sberIpAccountNumber;
    }

    public String sberIpBankBic() {
        return sberIpBankBic;
    }

    public String sberAccessToken() {
        return sberAccessToken;
    }

    public String sberRefreshToken() {
        return sberRefreshToken;
    }

    public long sberAccessTokenTtlSeconds() {
        return sberAccessTokenTtlSeconds;
    }

    public String sberCertPath() {
        return sberCertPath;
    }

    public String sberCertPassword() {
        return sberCertPassword;
    }

    public String sberCertAlias() {
        return sberCertAlias;
    }

    public String sberCertThumbprint() {
        return sberCertThumbprint;
    }

    public String sberSignCommand() {
        return sberSignCommand;
    }

    public String sberSignUrl() {
        return sberSignUrl;
    }

    public String sberSignSecret() {
        return sberSignSecret;
    }

    public String sberApiPrefix() {
        return sberApiPrefix == null || sberApiPrefix.isBlank() ? "/fintech/api/v1" : sberApiPrefix;
    }

    public boolean sberConfigured() {
        boolean hasClient = sberClientId != null && !sberClientId.isBlank();
        boolean hasToken = (sberAccessToken != null && !sberAccessToken.isBlank())
                || (sberRefreshToken != null && !sberRefreshToken.isBlank());
        boolean hasApi = sberApiUrl != null && !sberApiUrl.isBlank();
        // nominalAccountId и client_secret желательны, но bootstrap access_token
        // уже позволяет вызывать API; secret нужен для refresh.
        return hasApi && hasClient && hasToken;
    }

    public boolean sberNominalAccountConfigured() {
        return sberNominalAccountId != null && !sberNominalAccountId.isBlank();
    }

    public boolean sberSigningConfigured() {
        boolean hasUrl = sberSignUrl != null && !sberSignUrl.isBlank();
        boolean hasCommand = sberSignCommand != null && !sberSignCommand.isBlank();
        boolean hasP12 = sberCertPath != null && !sberCertPath.isBlank();
        return hasUrl || hasCommand || hasP12;
    }

    public boolean modulbankConfigured() {
        return modulbankApiUrl != null && !modulbankApiUrl.isBlank()
                && modulbankApiKey != null && !modulbankApiKey.isBlank()
                && modulbankAccountId != null && !modulbankAccountId.isBlank();
    }
}
