package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.CallingTablet;

/**
 * Routes des paiements (tag {@code payment} du contrat) réalisées : {@code recordCashPayment}. Les rôles reprennent
 * l'extension {@code x-roles} de l'opération ; ils sont aussi vérifiés par le filtre de sécurité, avant toute lecture de
 * la requête ({@code SecurityConfiguration}), après les contrôles d'entrée des jetons {@code DRIVER} (tablette
 * identifiée et non révoquée). Les erreurs de lecture de la requête sont rendues par {@link PaymentProblemHandler} ;
 * les refus métier sont rendus, et mémorisés avec la clé d'idempotence, par {@link PaymentIdempotency}.
 *
 * <p>{@code Idempotency-Key} est obligatoire (paramètre {@code IdempotencyKeyRequired} du contrat) : absent,
 * {@code 400 IDEMPOTENCY_KEY_MISSING} ; pas un UUID, {@code 400 VALIDATION_ERROR}. Le corps est contrôlé avant la clé
 * d'idempotence : un corps invalide reçoit {@code 400 VALIDATION_ERROR} sans rien mémoriser. L'heure du geste
 * ({@code occurredAt}) n'est contrôlée que dans son format (date-time avec fuseau) : sa valeur ne provoque jamais de
 * refus (ADR 0015, point 6).
 */
@RestController
class PaymentController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code recordCashPayment}. */
    static final String DRIVER_ROLE = "hasRole('DRIVER')";

    private final PaymentService payments;
    private final PaymentIdempotency idempotency;

    PaymentController(PaymentService payments, PaymentIdempotency idempotency) {
        this.payments = payments;
        this.idempotency = idempotency;
    }

    /**
     * {@code recordCashPayment} : 201 et le paiement {@code SUCCEEDED} (schéma {@code Payment}) ; la course passe à
     * {@code PAYEE} dans la même transaction. L'empreinte mémorisée avec la clé comprend la course, le montant, le motif
     * et l'heure du geste.
     */
    @PostMapping("/api/v1/payments/cash")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> recordCashPayment(
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody CashPaymentRequest request,
            HttpServletRequest http) {
        PaymentReader driver = PaymentCaller.currentReader();
        CallingTablet tablet = CallingTablet.required();
        CashPaymentOrder order = PaymentRules.cashPayment(request);
        return idempotency.execute(
                new PaymentIdempotency.Call(
                        driver.userId(),
                        idempotencyKey,
                        "recordCashPayment",
                        PaymentRules.fingerprint(order),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI()),
                () -> payments.recordCash(driver, tablet, order));
    }
}
