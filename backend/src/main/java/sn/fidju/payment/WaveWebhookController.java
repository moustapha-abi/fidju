package sn.fidju.payment;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code receiveWaveWebhook} : route sans jeton, protégée par la seule signature du corps brut. Signature absente ou
 * fausse : {@code 401}, rien n'est lu ni écrit.
 */
@RestController
class WaveWebhookController {

    static final String PATH = "/api/v1/payments/webhooks/wave";
    static final String SIGNATURE_HEADER = "Wave-Signature";

    /** Taille maximale d'une notification : limite technique d'une route publique. */
    static final int MAX_BODY_BYTES = 64 * 1024;

    private static final Logger log = LoggerFactory.getLogger(WaveWebhookController.class);

    private final WaveSignatureVerifier signatures;
    private final WaveWebhookService webhooks;

    WaveWebhookController(WaveSignatureVerifier signatures, WaveWebhookService webhooks) {
        this.signatures = signatures;
        this.webhooks = webhooks;
    }

    /** Schéma {@code WebhookAck}. */
    record WebhookAck(boolean received, boolean duplicate) {}

    @PostMapping(PATH)
    public WebhookAck receiveWaveWebhook(
            @RequestHeader(name = SIGNATURE_HEADER, required = false) String signature, HttpServletRequest request)
            throws IOException {
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            throw new PaymentException(PaymentErrorCode.WEBHOOK_PAYLOAD_INVALID, "Notification trop grande.");
        }
        if (!signatures.isValid(signature, body)) {
            log.warn("Notification Wave refusée : signature absente ou invalide.");
            throw new PaymentException(PaymentErrorCode.WEBHOOK_SIGNATURE_INVALID, "Signature invalide.");
        }
        WaveWebhookEvent event = WaveWebhookEvent.parse(body)
                .orElseThrow(() -> {
                    log.warn("Notification Wave signée illisible ({} octets).", body.length);
                    return new PaymentException(
                            PaymentErrorCode.WEBHOOK_PAYLOAD_INVALID, "Corps de notification illisible.");
                });
        // Corps reçu, réduit aux champs sans donnée sensible (WaveWebhookEvent).
        log.info("Notification Wave reçue : {}.", event);
        return new WebhookAck(true, !webhooks.receive(event));
    }
}
