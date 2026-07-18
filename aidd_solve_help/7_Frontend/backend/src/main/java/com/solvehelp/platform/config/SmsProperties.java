package com.solvehelp.platform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.sms")
public class SmsProperties {

    private boolean enabled;
    /** Базовый URL API, по умолчанию https://sms.ru */
    private String apiUrl = "https://sms.ru";
    private String apiKey = "";
    /** Имя отправителя в SMS.ru (если одобрено в кабинете). */
    private String sender = "";

    public boolean isConfigured() {
        return enabled
                && apiKey != null && !apiKey.isBlank()
                && apiUrl != null && !apiUrl.isBlank();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getApiUrl() {
        return apiUrl;
    }

    public void setApiUrl(String apiUrl) {
        this.apiUrl = apiUrl;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getSender() {
        return sender;
    }

    public void setSender(String sender) {
        this.sender = sender;
    }
}
