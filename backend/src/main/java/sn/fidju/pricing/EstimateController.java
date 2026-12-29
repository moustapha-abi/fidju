package sn.fidju.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Route de l'estimation du prix (tag {@code pricing} du contrat) : {@code createPriceEstimate}, rôles {@code PASSENGER},
 * {@code OPERATOR} et {@code DRIVER} ({@code x-roles}). Les erreurs de lecture et de saisie sont rendues par
 * {@link EstimateProblemHandler} ; les refus métier ({@code 422}) sont rendus et mémorisés avec la clé d'idempotence
 * par {@link EstimateIdempotency}. Le refus {@code 429 RATE_LIMITED} des essais de code promotionnel
 * ({@link PromoCodeAttempts}) annule la transaction et n'est jamais mémorisé.
 *
 * <p><strong>Avec un jeton</strong> : {@code Idempotency-Key} est obligatoire : absent, {@code 400
 * IDEMPOTENCY_KEY_MISSING} ; pas un UUID, {@code 400 VALIDATION_ERROR}. Le corps est contrôlé avant la clé
 * d'idempotence : un corps invalide reçoit {@code 400 VALIDATION_ERROR} sans rien mémoriser.
 *
 * <p><strong>Sans compte</strong> (ADR 0061, décision 3 ; contrat 3.9.0), appel admis par le filtre de sécurité (limite
 * de débit comprise) : {@code pickup} et {@code dropoff} seulement, {@code promoCode} ou {@code customerPhone} présent
 * refusé par {@code 401 UNAUTHENTICATED} avant tout calcul ; {@code Idempotency-Key} ignoré ; l'estimation est calculée
 * par {@link EstimateService#quote} et rien n'est enregistré ni mémorisé. Aucun identifiant d'appelant n'est lu.
 */
@RestController
class EstimateController {

    static final String PATH = "/api/v1/pricing/estimates";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String OPERATION = "createPriceEstimate";

    /**
     * {@code x-roles} de {@code createPriceEstimate} avec un jeton ; l'appel sans authentification, admis ou refusé par
     * le filtre de sécurité (limite de débit) avant d'arriver ici, est aussi permis.
     */
    static final String ESTIMATE_ROLES = "isAnonymous() or hasAnyRole('PASSENGER', 'OPERATOR', 'DRIVER')";

    private final EstimateService estimates;
    private final EstimateIdempotency idempotency;
    private final ObjectMapper mapper;

    EstimateController(EstimateService estimates, EstimateIdempotency idempotency, ObjectMapper mapper) {
        this.estimates = estimates;
        this.idempotency = idempotency;
        this.mapper = mapper;
    }

    /** {@code createPriceEstimate} : 201 et l'estimation (schéma {@code PriceEstimate}). */
    @PostMapping(PATH)
    @PreAuthorize(ESTIMATE_ROLES)
    public ResponseEntity<JsonNode> createPriceEstimate(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKeyHeader,
            @RequestBody EstimateRequest request,
            HttpServletRequest http) {
        if (PricingActor.isAnonymous()) {
            return createAnonymousEstimate(request);
        }
        UUID idempotencyKey = requiredIdempotencyKey(idempotencyKeyHeader);
        UUID callerId = PricingActor.requiredCallerId();
        EstimateRequesterRole role = EstimateRules.requesterRole(PricingActor.currentAuthorities());
        GeoPoint pickup = request.pickupPoint();
        GeoPoint dropoff = request.dropoffPoint();
        PhoneNumber customerPhone = EstimateRules.customerPhone(role, request.customerPhone());
        String promoCode = EstimateRules.promoCode(role, request.promoCode(), customerPhone);
        // Empreinte sur le numéro retenu seulement (null pour le passager et le chauffeur) : un numéro ignoré n'entre ni
        // dans la base ni dans l'empreinte mémorisée, qu'une recherche exhaustive pourrait inverser.
        String fingerprint = EstimateRules.fingerprint(
                pickup, dropoff, request.promoCode(), customerPhone == null ? null : customerPhone.value());
        return idempotency.execute(
                new EstimateIdempotency.Call(
                        callerId,
                        idempotencyKey,
                        OPERATION,
                        fingerprint,
                        HttpStatus.CREATED.value(),
                        http.getRequestURI()),
                () -> estimates.create(callerId, role, pickup, dropoff, customerPhone, promoCode));
    }

    /**
     * Estimation sans compte : rien n'est enregistré, aucun appelant n'est lu. {@code promoCode} ou
     * {@code customerPhone} présent : {@code 401 UNAUTHENTICATED}, rendu par la sécurité du cœur, avant tout contrôle du
     * corps et tout calcul.
     */
    private ResponseEntity<JsonNode> createAnonymousEstimate(EstimateRequest request) {
        if (request.promoCode() != null || request.customerPhone() != null) {
            throw new InsufficientAuthenticationException(
                    "Code promotionnel et numéro du client réservés aux appels avec un compte.");
        }
        PriceEstimateView estimate = estimates.quote(request.pickupPoint(), request.dropoffPoint());
        return ResponseEntity.status(HttpStatus.CREATED)
                .contentType(PricingProblems.contentType(HttpStatus.CREATED.value()))
                .body(mapper.valueToTree(estimate));
    }

    /**
     * {@code Idempotency-Key} d'un appel avec un jeton : absent ou vide, {@code 400 IDEMPOTENCY_KEY_MISSING} ; pas un
     * UUID, {@code 400 VALIDATION_ERROR} (champ {@code Idempotency-Key}).
     */
    private static UUID requiredIdempotencyKey(String header) {
        if (header == null || header.isBlank()) {
            throw PricingException.rejected(
                    PricingErrorCode.IDEMPOTENCY_KEY_MISSING,
                    "L'en-tête Idempotency-Key est obligatoire pour cette opération.");
        }
        try {
            return UUID.fromString(header.trim());
        } catch (IllegalArgumentException e) {
            throw PricingException.invalid(IDEMPOTENCY_KEY, "Le paramètre " + IDEMPOTENCY_KEY + " est invalide.");
        }
    }

    /** Corps {@code PriceEstimateRequest}. */
    record EstimateRequest(PointBody pickup, PointBody dropoff, String promoCode, String customerPhone) {

        GeoPoint pickupPoint() {
            return point(EstimateRules.PICKUP_FIELD, pickup);
        }

        GeoPoint dropoffPoint() {
            return point(EstimateRules.DROPOFF_FIELD, dropoff);
        }

        private static GeoPoint point(String field, PointBody body) {
            return body == null
                    ? EstimateRules.point(field, null, null, false)
                    : EstimateRules.point(field, body.lat(), body.lng(), true);
        }

        /** Le numéro et le code ne figurent jamais dans un journal. */
        @Override
        public String toString() {
            return "EstimateRequest[contenu masqué]";
        }
    }

    /** Schéma {@code Point} du contrat, tel qu'il est reçu. */
    record PointBody(Double lat, Double lng) {

        @Override
        public String toString() {
            return "Point[coordonnées masquées]";
        }
    }
}
