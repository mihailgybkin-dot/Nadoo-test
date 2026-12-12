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

    // Paygine «Кубышка» (Best2Pay) — тестовый сектор после онбординга
    @Value("${app.escrow.paygine.api-url:}")
    private String paygineApiUrl;

    @Value("${app.escrow.paygine.sector:}")
    private String paygineSector;

    @Value("${app.escrow.paygine.password:}")
    private String payginePassword;

    @Value("${app.escrow.paygine.token:}")
    private String paygineToken;

    @Value("${app.escrow.paygine.webhook-secret:}")
    private String paygineWebhookSecret;

    @Value("${app.escrow.paygine.currency:643}")
    private String paygineCurrency;

    /** TCP-хост для TLS (туннель), SNI остаётся из api-url. */
    @Value("${app.escrow.paygine.connect-host:}")
    private String paygineConnectHost;

    @Value("${app.escrow.paygine.connect-port:443}")
    private int paygineConnectPort;

    /**
     * Опциональный PAN для SDPayOut только если явно задан в env.
     * По умолчанию пусто: выплаты идут по token привязанной карты из ЛК, без зашитого MIR.
     */
    @Value("${app.escrow.paygine.test-payout-pan:}")
    private String paygineTestPayoutPan;

    /** НСПК bank_id для SDPayOutSBP. На тесте по умолчанию значение из письма Paygine. */
    @Value("${app.escrow.paygine.sbp-bank-id:}")
    private String paygineSbpBankId;

    /** Тестовый телефон СБП-выплаты (письмо Paygine). */
    @Value("${app.escrow.paygine.test-sbp-phone:70115110123}")
    private String paygineTestSbpPhone;

    /** case_id для webapi/test/SBPTestCase (Anna: 150 = успешная имитация оплаты). */
    @Value("${app.escrow.paygine.sbp-test-case-id:150}")
    private int paygineSbpTestCaseId;

    /** Кнопка «Имитировать оплату СБП» и POST /escrow/sbp-simulate. По умолчанию выключено. */
    @Value("${app.escrow.paygine.sbp-simulate-enabled:false}")
    private boolean paygineSbpSimulateEnabled;

    /**
     * На test.best2pay.net SDPayInDebit не отдаёт AUTHORIZED без браузера/3DS.
     * Если true — после успешного Register бронь с привязанной карты считается authorized,
     * чтобы можно было тестировать осмотр / залог / акты. На проде всегда выключено.
     */
    @Value("${app.escrow.paygine.test-card-hold-simulate:false}")
    private boolean paygineTestCardHoldSimulate;

    /** Р/с ИП для SDPurchase (acc_number + FiscalData). Пусто — списание на сектор без acc_number. */
    @Value("${app.escrow.paygine.platform-account:}")
    private String payginePlatformAccount;

    /**
     * Чек на SDPurchase (Anna): {@code fiscaldata} | {@code both} | {@code positions}.
     * Эталон B2P сейчас — только {@code fiscaldata}; {@code both} — прежний рабочий вариант.
     */
    @Value("${app.escrow.paygine.purchase-fiscal-mode:fiscaldata}")
    private String payginePurchaseFiscalMode;

    /** При ошибке SDPurchase пробовать прежние режимы (both → positions). */
    @Value("${app.escrow.paygine.purchase-fiscal-legacy-fallback:true}")
    private boolean payginePurchaseFiscalLegacyFallback;

    /**
     * Возврат с кубышки: {@code sd_reverse} (Anna, сектор настроен) | {@code piggy_payout} (прежний обход).
     */
    @Value("${app.escrow.paygine.refund-mode:sd_reverse}")
    private String paygineRefundMode;

    /** Если SDReverse не прошёл — отдать через SDPayOut/SBP (legacy). */
    @Value("${app.escrow.paygine.refund-piggy-fallback:false}")
    private boolean paygineRefundPiggyFallback;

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

    public String paygineApiUrl() {
        return paygineApiUrl;
    }

    public String paygineSector() {
        return paygineSector;
    }

    public String payginePassword() {
        return payginePassword;
    }

    public String paygineToken() {
        return paygineToken;
    }

    public String paygineWebhookSecret() {
        return paygineWebhookSecret;
    }

    public String paygineCurrency() {
        return paygineCurrency == null || paygineCurrency.isBlank() ? "643" : paygineCurrency;
    }

    public String paygineConnectHost() {
        return paygineConnectHost == null ? "" : paygineConnectHost.trim();
    }

    public int paygineConnectPort() {
        return paygineConnectPort > 0 ? paygineConnectPort : 443;
    }

    public boolean paygineConfigured() {
        return paygineApiUrl != null && !paygineApiUrl.isBlank()
                && paygineSector != null && !paygineSector.isBlank()
                && payginePassword != null && !payginePassword.isBlank();
    }

    public boolean isPaygineProvider() {
        String p = provider == null ? "" : provider.trim().toLowerCase();
        return "paygine".equals(p) || "best2pay".equals(p) || "kubyshka".equals(p);
    }

    public boolean paygineTestApi() {
        String u = paygineApiUrl == null ? "" : paygineApiUrl.toLowerCase();
        return u.contains("test.best2pay.net") || u.contains("test.");
    }

    /** Имитация СБП только у Paygine, только на тестовом API и только если флаг явно включён. */
    public boolean paygineSbpSimulateAllowed() {
        return paygineSbpSimulateEnabled && isPaygineProvider() && paygineTestApi();
    }

    public String paygineTestPayoutPan() {
        String pan = paygineTestPayoutPan == null ? "" : paygineTestPayoutPan.replaceAll("\\D", "");
        return pan.length() >= 16 ? pan : "";
    }

    public String paygineSbpBankId() {
        if (paygineTestApi()) {
            return "1crt88888881";
        }
        return paygineSbpBankId == null ? "" : paygineSbpBankId.trim();
    }

    public String paygineTestSbpPhone() {
        String p = paygineTestSbpPhone == null ? "" : paygineTestSbpPhone.replaceAll("\\D", "");
        return p.length() >= 10 ? p : "70115110123";
    }

    public int paygineSbpTestCaseId() {
        return paygineSbpTestCaseId > 0 ? paygineSbpTestCaseId : 150;
    }

    /** Имитация AUTHORIZED после Register на test API (без реального Debit 3DS) — пакет Anna 19.11. */
    public boolean paygineTestCardHoldSimulateAllowed() {
        return paygineTestCardHoldSimulate && isPaygineProvider() && paygineTestApi();
    }

    /**
     * {@code acc_number} для fee Register/SDPurchase.
     * Прод Anna: короткий номер счёта Paygine (например {@code 86650}); тест — часто 20-значный р/с.
     * Раньше требовали ровно 20 цифр → {@code 86650} обнулялся и SDPurchase/чеки не шли.
     */
    public String payginePlatformAccount() {
        String a = payginePlatformAccount == null ? "" : payginePlatformAccount.replaceAll("\\D", "");
        if (!a.isBlank() && a.length() >= 4 && a.length() <= 20) {
            return a;
        }
        String sber = sberIpAccountNumber == null ? "" : sberIpAccountNumber.replaceAll("\\D", "");
        if (!sber.isBlank() && sber.length() >= 4 && sber.length() <= 20) {
            return sber;
        }
        return "";
    }

    /** fiscaldata (Anna) | both (legacy) | positions. */
    public String payginePurchaseFiscalMode() {
        String m = payginePurchaseFiscalMode == null ? "" : payginePurchaseFiscalMode.trim().toLowerCase();
        if ("both".equals(m) || "positions".equals(m) || "fiscal_positions".equals(m)) {
            return "fiscal_positions".equals(m) ? "positions" : m;
        }
        return "fiscaldata";
    }

    public boolean payginePurchaseFiscalLegacyFallback() {
        return payginePurchaseFiscalLegacyFallback;
    }

    /** sd_reverse (Anna) | piggy_payout (legacy). */
    public String paygineRefundMode() {
        String m = paygineRefundMode == null ? "" : paygineRefundMode.trim().toLowerCase();
        if ("piggy_payout".equals(m) || "payout".equals(m) || "piggy".equals(m)) {
            return "piggy_payout";
        }
        return "sd_reverse";
    }

    public boolean paygineRefundPiggyFallback() {
        return paygineRefundPiggyFallback;
    }
}
