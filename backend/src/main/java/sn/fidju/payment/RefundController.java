package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code createRefund}, {@code listRefunds} et {@code recordRefundOutcome} (L1-PAY-03), réservés au support et à
 * l'administrateur, au support seul pour la saisie de l'issue ; rôles vérifiés aussi par le filtre de sécurité.
 * {@code Idempotency-Key} est facultatif ; la réponse mémorisée ne garde que l'identifiant du
 * remboursement, relu au rejeu dans son état du moment (ni motif, ni détail, ni commentaire copiés,
 * aucun nouvel appel au fournisseur).
 */
@RestController
class RefundController {

    /** {@code x-roles} de {@code createRefund} et de {@code listRefunds}. */
    static final String REFUND_ROLES = "hasAnyRole('SUPPORT', 'ADMIN')";

    /** {@code x-roles} de {@code recordRefundOutcome}. */
    static final String OUTCOME_ROLES = "hasRole('SUPPORT')";

    private final RefundService refunds;
    private final RefundStore store;
    private final PaymentIdempotency idempotency;
    private final ObjectMapper mapper;

    RefundController(
            RefundService refunds, RefundStore store, PaymentIdempotency idempotency, ObjectMapper mapper) {
        this.refunds = refunds;
        this.store = store;
        this.idempotency = idempotency;
        this.mapper = mapper;
    }

    @PostMapping("/api/v1/payments/{paymentId}/refunds")
    @PreAuthorize(REFUND_ROLES)
    public ResponseEntity<JsonNode> createRefund(
            @PathVariable("paymentId") UUID paymentId,
            @RequestHeader(name = PaymentController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody RefundRequest request,
            HttpServletRequest http) {
        RefundOrder order = RefundRules.order(paymentId, request);
        PaymentReader reader = PaymentCaller.currentReader();
        String role = reader.authorities().contains(PaymentReader.ADMIN_AUTHORITY) ? "ADMIN" : "SUPPORT";

        AtomicReference<StoredRefund> created = new AtomicReference<>();
        ResponseEntity<JsonNode> response = null;
        if (idempotencyKey == null) {
            created.set(refunds.reserve(reader.userId(), role, order));
        } else {
            response = idempotency.execute(
                    new PaymentIdempotency.Call(
                            reader.userId(),
                            idempotencyKey,
                            "createRefund",
                            RefundRules.fingerprint(order),
                            HttpStatus.CREATED.value(),
                            http.getRequestURI(),
                            RefundController::identifierOnly,
                            this::current),
                    () -> {
                        StoredRefund refund = refunds.reserve(reader.userId(), role, order);
                        created.set(refund);
                        return RefundView.of(refund);
                    });
        }
        StoredRefund refund = created.get();
        if (refund == null) {
            // Refus ou rejeu : rien à demander au fournisseur.
            return response;
        }
        // La réservation est validée : l'appel se fait hors de la transaction.
        if (refund.status() == RefundStatus.PENDING) {
            refund = refunds.callProvider(refund);
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .contentType(MediaType.APPLICATION_JSON)
                .body(mapper.valueToTree(RefundView.of(refund)));
    }

    @PostMapping("/api/v1/refunds/{refundId}/outcome")
    @PreAuthorize(OUTCOME_ROLES)
    public ResponseEntity<JsonNode> recordRefundOutcome(
            @PathVariable("refundId") UUID refundId,
            @RequestHeader(name = PaymentController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody RefundOutcomeRequest request,
            HttpServletRequest http) {
        RefundOutcomeOrder order = RefundRules.outcomeOrder(refundId, request);
        UUID userId = PaymentCaller.requiredUserId();

        if (idempotencyKey == null) {
            StoredRefund refund = refunds.recordOutcome(userId, "SUPPORT", order);
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.valueToTree(RefundView.of(refund)));
        }
        return idempotency.execute(
                new PaymentIdempotency.Call(
                        userId,
                        idempotencyKey,
                        "recordRefundOutcome",
                        RefundRules.outcomeFingerprint(order),
                        HttpStatus.OK.value(),
                        http.getRequestURI(),
                        RefundController::identifierOnly,
                        this::current),
                () -> RefundView.of(refunds.recordOutcome(userId, "SUPPORT", order)));
    }

    @GetMapping("/api/v1/refunds")
    @PreAuthorize(REFUND_ROLES)
    public RefundService.RefundPage listRefunds(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "rideId", required = false) UUID rideId,
            @RequestParam(name = "status", required = false) RefundStatus status,
            @RequestParam(name = "from", required = false) Instant from,
            @RequestParam(name = "to", required = false) Instant to) {
        return refunds.list(PaymentCaller.currentReader(), rideId, status, from, to, cursor, limit);
    }

    /** Réponse à mémoriser : l'identifiant seul ; un refus (Problem Details) est gardé tel quel. */
    private static JsonNode identifierOnly(JsonNode response) {
        if (response instanceof ObjectNode refund && refund.has("paymentId")) {
            refund.retain("id");
        }
        return response;
    }

    /** Réponse rejouée : le remboursement tel qu'il est enregistré au moment du rejeu. */
    private JsonNode current(JsonNode response) {
        if (response.has("code")) {
            return response;
        }
        return store.findById(UUID.fromString(response.path("id").asText()))
                .<JsonNode>map(refund -> mapper.valueToTree(RefundView.of(refund)))
                .orElse(response);
    }
}
