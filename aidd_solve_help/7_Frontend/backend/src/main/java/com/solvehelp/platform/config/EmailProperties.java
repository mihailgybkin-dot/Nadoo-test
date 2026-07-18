package com.solvehelp.platform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.email")
public class EmailProperties {

    private String smtpHost = "";
    private int smtpPort = 587;
    private String smtpUser = "";
    private String smtpPassword = "";
    private String from = "";
    /** HTTPS-релей на REG.RU, если VPS блокирует SMTP (VDSina и др.). */
    private String relayUrl = "";
    private String relaySecret = "";

    public boolean isConfigured() {
        return smtpHost != null && !smtpHost.isBlank()
                && smtpUser != null && !smtpUser.isBlank()
                && smtpPassword != null && !smtpPassword.isBlank()
                && from != null && !from.isBlank();
    }

    public String getSmtpHost() {
        return smtpHost;
    }

    public void setSmtpHost(String smtpHost) {
        this.smtpHost = smtpHost;
    }

    public int getSmtpPort() {
        return smtpPort;
    }

    public void setSmtpPort(int smtpPort) {
        this.smtpPort = smtpPort;
    }

    public String getSmtpUser() {
        return smtpUser;
    }

    public void setSmtpUser(String smtpUser) {
        this.smtpUser = smtpUser;
    }

    public String getSmtpPassword() {
        return smtpPassword;
    }

    public void setSmtpPassword(String smtpPassword) {
        this.smtpPassword = smtpPassword;
    }

    public String getFrom() {
        return from;
    }

    public void setFrom(String from) {
        this.from = from;
    }

    public String getRelayUrl() {
        return relayUrl;
    }

    public void setRelayUrl(String relayUrl) {
        this.relayUrl = relayUrl;
    }

    public String getRelaySecret() {
        return relaySecret;
    }

    public void setRelaySecret(String relaySecret) {
        this.relaySecret = relaySecret;
    }
}
