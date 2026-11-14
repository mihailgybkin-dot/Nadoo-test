package com.solvehelp.platform.web.payments;

import com.solvehelp.platform.payment.paygine.PaygineEscrowWebhookService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Webhook Paygine / Best2Pay (Кубышка). ПЦ ждёт ответ {@code ok} (text/plain).
 */
@Slf4j
@RestController
@RequestMapping("/payments")
@RequiredArgsConstructor
public class PaygineEscrowWebhookController {

    private final PaygineEscrowWebhookService webhookService;

    @PostMapping(value = "/paygine-escrow-webhook", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> handle(HttpServletRequest request) throws IOException {
        String body = StreamUtils.copyToString(request.getInputStream(), StandardCharsets.UTF_8);
        PaygineEscrowWebhookService.Result r = webhookService.handleRaw(body);
        if (r == PaygineEscrowWebhookService.Result.BAD_SIGNATURE) {
            return ResponseEntity.status(403).contentType(MediaType.TEXT_PLAIN).body("invalid signature");
        }
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body("ok");
    }
}
