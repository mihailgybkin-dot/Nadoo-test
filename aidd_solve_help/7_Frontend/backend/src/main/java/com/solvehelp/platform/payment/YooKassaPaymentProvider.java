package com.solvehelp.platform.payment;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Реализация {@link PaymentProvider} поверх ЮKassa.
 *
 * TODO(owner): подключить ЮKassa — заполнить env YUKASSA_SHOP_ID, YUKASSA_SECRET_KEY,
 * YUKASSA_WEBHOOK_SECRET (application.yml, ключи app.payment.yookassa.*). После заполнения
 * платежи и webhook начнут работать без изменений кода.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class YooKassaPaymentProvider implements PaymentProvider {

    /**
     * Официальные IP-диапазоны, с которых ЮKassa шлёт webhook-уведомления:
     * https://yookassa.ru/developers/using-api/webhooks#ip
     */
    private static final List<String> YOOKASSA_IPV4_CIDRS = List.of(
            "185.71.76.0/27",
            "185.71.77.0/27",
            "77.75.153.0/25",
            "77.75.156.11/32",
            "77.75.156.35/32",
            "77.75.154.128/25"
    );
    private static final String YOOKASSA_IPV6_PREFIX = "2a02:5180:";

    private final YooKassaClient yooKassaClient;
    private final EscrowPaymentProperties escrowPaymentProperties;

    @Override
    public boolean isConfigured() {
        return yooKassaClient.isConfigured();
    }

    @Override
    public boolean isStubMode() {
        return yooKassaClient.isStubMode();
    }

    @Override
    public Optional<CreatedPayment> createPayment(BigDecimal amountRub, String returnUrl,
                                                  String description, Map<String, String> metadata) {
        if (escrowPaymentProperties.isPaygineProvider()) {
            log.info("YooKassa createPayment skipped: payments go through Paygine");
            return Optional.empty();
        }
        return yooKassaClient.createPayment(amountRub, returnUrl, description, metadata)
                .map(r -> new CreatedPayment(r.paymentId(), r.confirmationUrl()));
    }

    @Override
    public Optional<CreatedPayout> createPayout(BigDecimal amountRub, String destinationType,
                                                String destination, String description,
                                                Map<String, String> metadata) {
        if (escrowPaymentProperties.isPaygineProvider()) {
            log.info("YooKassa createPayout skipped: payouts go through Paygine");
            return Optional.empty();
        }
        return yooKassaClient.createPayout(amountRub, destinationType, destination, description)
                .map(r -> new CreatedPayout(r.payoutId(), r.status()));
    }

    @Override
    public Optional<String> checkPaymentStatus(String paymentId) {
        return yooKassaClient.checkPaymentStatus(paymentId);
    }

    @Override
    public Optional<SavedPaymentMethod> extractSavedPaymentMethod(String paymentId) {
        return yooKassaClient.extractSavedPaymentMethod(paymentId)
                .map(m -> new SavedPaymentMethod(m.id(), m.type(), m.last4(), m.title()));
    }

    @Override
    public boolean capturePayment(String paymentId, BigDecimal amountRub) {
        return yooKassaClient.capturePayment(paymentId, amountRub);
    }

    @Override
    public boolean cancelPayment(String paymentId) {
        return yooKassaClient.cancelPayment(paymentId);
    }

    @Override
    public boolean isTrustedWebhookSource(String remoteIp) {
        if (remoteIp == null || remoteIp.isBlank()) {
            return false;
        }
        String ip = remoteIp.trim();
        if (isStubMode() && (ip.equals("127.0.0.1") || ip.equals("0:0:0:0:0:0:0:1") || ip.equals("::1"))) {
            return true;
        }
        if (ip.contains(":")) {
            return ip.toLowerCase().startsWith(YOOKASSA_IPV6_PREFIX);
        }
        long addr = ipv4ToLong(ip);
        if (addr < 0) {
            return false;
        }
        for (String cidr : YOOKASSA_IPV4_CIDRS) {
            if (ipv4InCidr(addr, cidr)) {
                return true;
            }
        }
        return false;
    }

    private static long ipv4ToLong(String ip) {
        String[] parts = ip.split("\\.");
        if (parts.length != 4) {
            return -1;
        }
        long result = 0;
        for (String p : parts) {
            int v;
            try {
                v = Integer.parseInt(p);
            } catch (NumberFormatException e) {
                return -1;
            }
            if (v < 0 || v > 255) {
                return -1;
            }
            result = (result << 8) | v;
        }
        return result;
    }

    private static boolean ipv4InCidr(long addr, String cidr) {
        String[] parts = cidr.split("/");
        long base = ipv4ToLong(parts[0]);
        int prefix = Integer.parseInt(parts[1]);
        long mask = prefix == 0 ? 0 : (-1L << (32 - prefix)) & 0xFFFFFFFFL;
        return (addr & mask) == (base & mask);
    }
}
