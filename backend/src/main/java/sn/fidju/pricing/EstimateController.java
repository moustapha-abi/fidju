package sn.fidju.pricing;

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
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Route de l'estimation du prix (tag {@code pricing} du contrat) : {@code createPriceEstimate}, rôles {@code PASSENGER},
 * {@code OPERATOR} et {@code DRIVER} ({@code x-roles}). Les erreurs de lecture et de saisie sont rendues par
 * {@link EstimateProblemHandler} ; les refus métier ({@code 422}) sont rendus et mémorisés avec la clé d'idempotence
 * par {@link EstimateIdempotency}.
 *
 * <p>{@code Idempotency-Key} est obligatoire : absent, {@code 400 IDEMPOTENCY_KEY_MISSING} ; pas un UUID,
 * {@code 400 VALIDATION_ERROR}. Le corps est contrôlé avant la clé d'idempotence : un corps invalide reçoit
 * {@code 400 VALIDATION_ERROR} sans rien mémoriser.
 */
@RestController
class EstimateController {

    static final String PATH = "/api/v1/pricing/estimates";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String OPERATION = "createPriceEstimate";

    /** {@code x-roles} de {@code createPriceEstimate}. */
    static final String ESTIMATE_ROLES = "hasAnyRole('PASSENGER', 'OPERATOR', 'DRIVER')";

    private final EstimateService estimates;
    private final EstimateIdempotency idempotency;

    EstimateController(EstimateService estimates, EstimateIdempotency idempotency) {
        this.estimates = estimates;
        this.idempotency = idempotency;
    }

    /** {@code createPriceEstimate} : 201 et l'estimation (schéma {@code PriceEstimate}). */
    @PostMapping(PATH)
    @PreAuthorize(ESTIMATE_ROLES)
    public ResponseEntity<JsonNode> createPriceEstimate(
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody EstimateRequest request,
            HttpServletRequest http) {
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
