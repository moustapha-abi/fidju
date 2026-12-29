package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.payment.PaymentConsultationService.PaymentPage;
import sn.fidju.payment.UnpaidRideViews.UnpaidRideFilter;
import sn.fidju.payment.UnpaidRideViews.UnpaidRidePage;
import sn.fidju.shared.CallingTablet;

/**
 * Routes des paiements (tag {@code payment} du contrat) réalisées : {@code recordCashPayment}, {@code declareWaveQrPayment},
 * {@code initiateMobileMoneyPayment}, {@code listUnpaidRides}, {@code getPayment}, {@code listRidePayments} {@code getRideReceipt} et {@code sendRideReceiptSms}. Les rôles reprennent l'extension {@code x-roles} de l'opération ; ils sont aussi vérifiés
 * par le filtre de sécurité, avant toute lecture de la requête ({@code SecurityConfiguration}), après les contrôles
 * d'entrée des jetons {@code DRIVER} (tablette identifiée et non révoquée). Les erreurs de lecture de la requête sont
 * rendues par {@link PaymentProblemHandler} ; les refus métier de l'encaissement sont rendus, et mémorisés avec la clé
 * d'idempotence, par {@link PaymentIdempotency}.
 *
 * <p>Encaissement : {@code Idempotency-Key} est obligatoire (paramètre {@code IdempotencyKeyRequired} du contrat) : absent,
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

    /** {@code x-roles} de {@code listUnpaidRides}. */
    static final String UNPAID_RIDES_ROLES = "hasAnyRole('OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')";

    /** {@code x-roles} de {@code getPayment} et de {@code listRidePayments} : tous les rôles du contrat sauf {@code TABLET}. */
    static final String CONSULTATION_ROLES =
            "hasAnyRole('PASSENGER', 'DRIVER', 'OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')";

    /** {@code x-roles} de {@code getRideReceipt}. */
    static final String RECEIPT_ROLES = "hasAnyRole('PASSENGER', 'OPERATOR', 'SUPPORT')";

    private final PaymentService payments;
    private final PaymentIdempotency idempotency;
    private final UnpaidRideService unpaidRides;
    private final PaymentConsultationService consultation;
    private final PaymentReceiptService receipts;

    private final PaymentReceiptSmsService receiptSms;

    /** {@code x-roles} de {@code initiateMobileMoneyPayment}. */
    static final String PASSENGER_ROLE = "hasRole('PASSENGER')";

    private final MobileMoneyPaymentService mobileMoney;

    PaymentController(
            MobileMoneyPaymentService mobileMoney,
            PaymentService payments,
            PaymentIdempotency idempotency,
            UnpaidRideService unpaidRides,
            PaymentConsultationService consultation,
            PaymentReceiptService receipts,
            PaymentReceiptSmsService receiptSms) {
        this.receiptSms = receiptSms;
        this.mobileMoney = mobileMoney;
        this.payments = payments;
        this.idempotency = idempotency;
        this.unpaidRides = unpaidRides;
        this.consultation = consultation;
        this.receipts = receipts;
    }

    /**
     * {@code getRideReceipt} : 200 et le reçu (schéma {@code Receipt}) d'une course {@code PAYEE}. Course inconnue ou
     * hors du périmètre de l'appelant : {@code 404 RESOURCE_NOT_FOUND}, qui ne révèle pas son existence ; course du
     * périmètre qui n'est pas {@code PAYEE} : {@code 409 RIDE_NOT_PAID}.
     */
    @GetMapping("/api/v1/rides/{rideId}/receipt")
    @PreAuthorize(RECEIPT_ROLES)
    public PaymentReceiptView getRideReceipt(@PathVariable("rideId") UUID rideId) {
        return receipts.get(PaymentCaller.currentReader(), rideId);
    }

    /**
     * {@code sendRideReceiptSms} : 202 et le numéro masqué. {@code Idempotency-Key} obligatoire ; aucun corps : le
     * destinataire est toujours le numéro de la course.
     */
    @PostMapping("/api/v1/rides/{rideId}/receipt/sms")
    @PreAuthorize(RECEIPT_ROLES)
    public ResponseEntity<JsonNode> sendRideReceiptSms(
            @PathVariable("rideId") UUID rideId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            HttpServletRequest http) {
        PaymentReader reader = PaymentCaller.currentReader();
        return idempotency.execute(
                new PaymentIdempotency.Call(
                        reader.userId(),
                        idempotencyKey,
                        "sendRideReceiptSms",
                        rideId.toString(),
                        HttpStatus.ACCEPTED.value(),
                        http.getRequestURI()),
                () -> receiptSms.request(reader, rideId));
    }

    /**
     * {@code getPayment} : 200 et le paiement (schéma {@code Payment}). Paiement inconnu, identifiant qui n'est pas un
     * UUID, ou paiement d'une course hors du périmètre de l'appelant (passager ou chauffeur d'une autre course,
     * chauffeur hors de la tablette du véhicule de la course) : même réponse {@code 404 RESOURCE_NOT_FOUND}, qui ne
     * révèle pas son existence. Le motif d'écart suit {@link PaymentReader#seesDiscrepancyReason}.
     */
    @GetMapping("/api/v1/payments/{paymentId}")
    @PreAuthorize(CONSULTATION_ROLES)
    public PaymentView getPayment(@PathVariable("paymentId") UUID paymentId) {
        return consultation.get(PaymentCaller.currentReader(), paymentId, callingVehicleId());
    }

    /**
     * {@code listRidePayments} : 200 et une page de paiements (schéma {@code PaymentPage}), par heure de réception
     * croissante. {@code limit} hors bornes ou curseur illisible (curseur d'une autre course compris) :
     * {@code 400 VALIDATION_ERROR}. Course inconnue ou hors du périmètre de l'appelant : {@code 404
     * RESOURCE_NOT_FOUND}.
     */
    @GetMapping("/api/v1/rides/{rideId}/payments")
    @PreAuthorize(CONSULTATION_ROLES)
    public PaymentPage listRidePayments(
            @PathVariable("rideId") UUID rideId,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit) {
        return consultation.listOfRide(PaymentCaller.currentReader(), rideId, cursor, limit, callingVehicleId());
    }

    /** Véhicule de la tablette appelante (jeton {@code DRIVER}), {@code null} pour tout autre jeton. */
    private static UUID callingVehicleId() {
        return CallingTablet.current().map(CallingTablet::vehicleId).orElse(null);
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

    /**
     * {@code initiateMobileMoneyPayment} : 201 et le paiement {@code PENDING} avec son {@code checkoutUrl}. Le montant
     * vient de la course, jamais de la requête. Erreur du fournisseur : {@code 502 PAYMENT_PROVIDER_ERROR}, non
     * mémorisée.
     */
    @PostMapping("/api/v1/payments/mobile-money")
    @PreAuthorize(PASSENGER_ROLE)
    public ResponseEntity<JsonNode> initiateMobileMoneyPayment(
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody MobileMoneyPaymentRequest request,
            HttpServletRequest http) {
        PaymentReader passenger = PaymentCaller.currentReader();
        MobileMoneyPaymentOrder order = PaymentRules.mobileMoneyPayment(request);
        return idempotency.execute(
                new PaymentIdempotency.Call(
                        passenger.userId(),
                        idempotencyKey,
                        "initiateMobileMoneyPayment",
                        PaymentRules.fingerprint(order),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI(),
                        mobileMoney::withoutCheckoutUrl,
                        mobileMoney::withCurrentCheckoutUrl),
                () -> mobileMoney.initiate(passenger, order));
    }

    /**
     * {@code declareWaveQrPayment} : 201 et le paiement {@code SUCCEEDED} (schéma {@code Payment}) ; la course passe à
     * {@code PAYEE} dans la même transaction, et le paiement Wave en ligne {@code PENDING} de la course est annulé. Seul le
     * chauffeur ({@code DRIVER}) est admis : tout autre rôle reçoit {@code 403}. L'empreinte mémorisée avec la clé
     * comprend la course, le montant et l'heure de la déclaration.
     */
    @PostMapping("/api/v1/rides/{rideId}/payments/wave-qr")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> declareWaveQrPayment(
            @PathVariable("rideId") UUID rideId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody WaveQrPaymentRequest request,
            HttpServletRequest http) {
        PaymentReader driver = PaymentCaller.currentReader();
        CallingTablet tablet = CallingTablet.required();
        WaveQrPaymentOrder order = PaymentRules.waveQrDeclaration(rideId, idempotencyKey, request);
        return idempotency.execute(
                new PaymentIdempotency.Call(
                        driver.userId(),
                        idempotencyKey,
                        "declareWaveQrPayment",
                        PaymentRules.fingerprint(order),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI()),
                () -> payments.declareWaveQr(driver, tablet, order));
    }

    /**
     * {@code listUnpaidRides} : 200 et une page de courses non payées (schéma {@code UnpaidRidePage}), par heure de fin
     * de course croissante. Paramètre invalide ({@code overdue} autre que {@code true} ou {@code false}, identifiant
     * qui n'est pas un UUID, mode de paiement inconnu, date sans fuseau), {@code limit} hors bornes ou curseur
     * illisible : {@code 400 VALIDATION_ERROR}. Les bornes {@code from} et {@code to} sont tronquées à la
     * milliseconde, comme dans {@code listRides}. Aucune clé {@code Idempotency-Key} : lecture seule.
     */
    @GetMapping("/api/v1/payments/unpaid-rides")
    @PreAuthorize(UNPAID_RIDES_ROLES)
    public UnpaidRidePage listUnpaidRides(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "overdue", required = false) String overdue,
            @RequestParam(name = "driverId", required = false) UUID driverId,
            @RequestParam(name = "shiftId", required = false) UUID shiftId,
            @RequestParam(name = "paymentMethod", required = false) PaymentMethod paymentMethod,
            @RequestParam(name = "from", required = false) Instant from,
            @RequestParam(name = "to", required = false) Instant to) {
        PaymentReader reader = PaymentCaller.currentReader();
        UnpaidRideFilter filter = new UnpaidRideFilter(
                PaymentRules.overdueFilter(overdue),
                driverId,
                shiftId,
                paymentMethod,
                PaymentRules.truncated(from),
                PaymentRules.truncated(to));
        return unpaidRides.list(reader, filter, cursor, limit);
    }
}
