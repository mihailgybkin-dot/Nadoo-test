package com.solvehelp.platform.web.payments;

import com.solvehelp.platform.payment.PaymentProvider;
import com.solvehelp.platform.service.CardPaymentsService;
import com.solvehelp.platform.service.DealsService;
import com.solvehelp.platform.service.EscrowPaymentService;
import com.solvehelp.platform.service.RentalCardPaymentService;
import com.solvehelp.platform.service.SubscriptionService;
import com.solvehelp.platform.service.WalletPaymentsService;
import com.solvehelp.platform.payment.SberNominalEscrowProvider;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Принимает вебхуки от ЮKassa при смене статуса платежа.
 */
@Slf4j
@RestController
@RequestMapping("/payments")
@RequiredArgsConstructor
public class YooKassaWebhookController {

    private final DealsService dealsService;
    private final EscrowPaymentService escrowPaymentService;
    private final SubscriptionService subscriptionService;
    private final WalletPaymentsService walletPaymentsService;
    private final CardPaymentsService cardPaymentsService;
    private final RentalCardPaymentService rentalCardPaymentService;
    private final PaymentProvider paymentProvider;

    @PostMapping("/yookassa-webhook")
    public ResponseEntity<Void> yookassaWebhook(@RequestBody Map<String, Object> payload,
                                                HttpServletRequest request) {
        if (!paymentProvider.isConfigured() && !paymentProvider.isStubMode()) {
            log.warn("YooKassa webhook rejected: provider is not configured");
            return ResponseEntity.status(503).build();
        }

        String remoteIp = resolveClientIp(request);
        if (!paymentProvider.isTrustedWebhookSource(remoteIp)) {
            log.warn("YooKassa webhook rejected: untrusted source IP {}", remoteIp);
            return ResponseEntity.status(403).build();
        }

        try {
            String event = (String) payload.get("event");
            if (!"payment.succeeded".equals(event) && !"payment.waiting_for_capture".equals(event)) {
                return ResponseEntity.ok().build();
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> object = (Map<String, Object>) payload.get("object");
            if (object == null) return ResponseEntity.ok().build();
            String paymentId = object.get("id") != null ? object.get("id").toString() : null;
            if (paymentId == null || paymentId.isBlank()) {
                return ResponseEntity.ok().build();
            }

            String verifiedStatus = paymentProvider.checkPaymentStatus(paymentId).orElse(null);
            if (verifiedStatus == null) {
                return ResponseEntity.ok().build();
            }

            @SuppressWarnings("unchecked")
            Map<String, Object> metadata = (Map<String, Object>) object.get("metadata");
            if (metadata == null) return ResponseEntity.ok().build();

            Object flow = metadata.get("flow");

            // Холд залога (waiting_for_capture).
            if ("payment.waiting_for_capture".equals(event)
                    || "waiting_for_capture".equals(verifiedStatus)) {
                if (RentalCardPaymentService.FLOW_DEPOSIT_HOLD.equals(flow)
                        && metadata.get("deal_id") != null) {
                    if (!"waiting_for_capture".equals(verifiedStatus) && !"succeeded".equals(verifiedStatus)) {
                        log.warn("Deposit hold {} status {}", paymentId, verifiedStatus);
                        return ResponseEntity.ok().build();
                    }
                    UUID dealId = UUID.fromString(metadata.get("deal_id").toString());
                    if (rentalCardPaymentService.onDepositHoldAuthorized(dealId, paymentId)) {
                        log.info("Deposit hold authorized for deal {} payment {}", dealId, paymentId);
                    }
                }
                return ResponseEntity.ok().build();
            }

            // Ниже — только succeeded.
            if (!"succeeded".equals(verifiedStatus) || !"payment.succeeded".equals(event)) {
                return ResponseEntity.ok().build();
            }

            Object topUpIdObj = metadata.get("top_up_id");
            if (topUpIdObj != null) {
                if (walletPaymentsService.onTopUpPaymentSucceeded(paymentId)) {
                    log.info("Wallet top-up credited after YooKassa payment {}", paymentId);
                }
                return ResponseEntity.ok().build();
            }

            if ("card_bind".equals(flow)) {
                Object userIdObj = metadata.get("user_id");
                UUID userId = userIdObj != null ? UUID.fromString(userIdObj.toString()) : null;
                if (cardPaymentsService.onCardBindPaymentSucceeded(paymentId, userId)) {
                    log.info("Card bound after YooKassa payment {}", paymentId);
                }
                return ResponseEntity.ok().build();
            }

            Object subscriptionFlag = metadata.get("subscription");
            if ("premium".equals(subscriptionFlag) || "legal_entity".equals(subscriptionFlag)) {
                Object userIdObj = metadata.get("user_id");
                if (userIdObj != null) {
                    UUID userId = UUID.fromString(userIdObj.toString());
                    subscriptionService.activateFromPayment(userId, paymentId);
                    log.info("Premium subscription activated for user {} after YooKassa payment", userId);
                }
                return ResponseEntity.ok().build();
            }

            Object dealIdObj = metadata.get("deal_id");
            if (dealIdObj != null && RentalCardPaymentService.FLOW_RENT_CAPTURE.equals(flow)) {
                UUID dealId = UUID.fromString(dealIdObj.toString());
                if (rentalCardPaymentService.onRentCaptureSucceeded(dealId, paymentId)) {
                    log.info("Rent captured for deal {} payment {}", dealId, paymentId);
                }
                return ResponseEntity.ok().build();
            }

            if (dealIdObj != null && RentalCardPaymentService.FLOW_DEPOSIT_HOLD_FEE.equals(flow)) {
                UUID dealId = UUID.fromString(dealIdObj.toString());
                if (rentalCardPaymentService.onDepositHoldFeeSucceeded(dealId, paymentId)) {
                    log.info("Deposit hold fee captured for deal {} payment {}", dealId, paymentId);
                }
                return ResponseEntity.ok().build();
            }

            if (dealIdObj != null && RentalCardPaymentService.FLOW_RENTAL_RENEWAL.equals(flow)) {
                UUID dealId = UUID.fromString(dealIdObj.toString());
                BigDecimal amount = null;
                String periodLabel = "период";
                if (metadata.get("amount_rub") != null) {
                    try {
                        amount = new java.math.BigDecimal(metadata.get("amount_rub").toString());
                    } catch (Exception ignored) {
                        // ignore
                    }
                }
                if (metadata.get("period_label") != null) {
                    periodLabel = metadata.get("period_label").toString();
                }
                if (amount != null && rentalCardPaymentService.onRenewalCaptureSucceeded(
                        dealId, paymentId, amount, periodLabel, "Аренда")) {
                    log.info("Rental renewal captured for deal {} payment {}", dealId, paymentId);
                }
                return ResponseEntity.ok().build();
            }

            if (dealIdObj != null && RentalCardPaymentService.FLOW_DEPOSIT_HOLD.equals(flow)) {
                // На всякий случай: если холд сразу перешёл в succeeded (редкий кейс).
                UUID dealId = UUID.fromString(dealIdObj.toString());
                if (rentalCardPaymentService.onDepositHoldAuthorized(dealId, paymentId)) {
                    log.info("Deposit hold (succeeded) for deal {}", dealId);
                }
                return ResponseEntity.ok().build();
            }

            if (dealIdObj != null && SberNominalEscrowProvider.METADATA_FLOW.equals(flow)) {
                UUID dealId = UUID.fromString(dealIdObj.toString());
                if (escrowPaymentService.onHoldSucceeded(dealId, paymentId)) {
                    log.info("Deal {} escrow held after YooKassa payment {}", dealId, paymentId);
                }
                return ResponseEntity.ok().build();
            }

            if (dealIdObj == null) return ResponseEntity.ok().build();

            UUID dealId = UUID.fromString(dealIdObj.toString());
            if (dealsService.onYooKassaPaymentSucceeded(dealId, paymentId)) {
                log.info("Deal {} activated after YooKassa payment", dealId);
            }
        } catch (Exception e) {
            log.warn("YooKassa webhook parse error", e);
        }
        return ResponseEntity.ok().build();
    }

    private static String resolveClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
