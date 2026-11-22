package sn.fidju.dispatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.GeoPoint;

/**
 * Routes des propositions de course au chauffeur (tag {@code dispatch} du contrat, L1-DSP-01, partie 4b) :
 * {@code getCurrentDispatchOffer}, {@code acceptDispatchOffer} et {@code declineDispatchOffer}, toutes du rôle
 * {@code DRIVER} (filtre de sécurité, puis {@code @PreAuthorize}). Les erreurs sont rendues par
 * {@link DispatchProblemHandler} ; les refus métier des deux réponses sont rendus, et mémorisés avec la clé
 * d'idempotence, par {@link DispatchIdempotency}.
 *
 * <p>{@code Idempotency-Key} est obligatoire sur les deux réponses (paramètre {@code IdempotencyKeyRequired}) : absent,
 * {@code 400 IDEMPOTENCY_KEY_MISSING} ; pas un UUID, {@code 400 VALIDATION_ERROR}. Le corps, facultatif, est contrôlé
 * avant la clé : un corps invalide reçoit {@code 400 VALIDATION_ERROR} sans rien mémoriser. L'empreinte mémorisée avec la
 * clé comprend l'opération, la proposition, la tablette appelante (la même clé depuis une autre tablette est une autre
 * requête, {@code 422 IDEMPOTENCY_KEY_REUSED}) et le corps ; seul son hachage SHA-256 est conservé. L'heure du geste
 * ({@code occurredAt}) n'est contrôlée que dans son format : sa valeur ne provoque jamais de refus (ADR 0015, point 6).
 *
 * <p>Minimisation : la position facultative de {@code RideTransition} est contrôlée mais n'a ni colonne ni journal ; elle
 * n'entre que dans l'empreinte d'idempotence. Le motif d'un refus est contrôlé (500 caractères) et n'est pas conservé.
 */
@RestController
class DispatchOfferController {

    static final String IDEMPOTENCY_KEY = DispatchSettingsController.IDEMPOTENCY_KEY;

    /** {@code x-roles} des trois opérations. */
    static final String DRIVER_ROLE = "hasRole('DRIVER')";

    /** Longueur maximale du motif d'un refus ({@code DispatchOfferDecline.reason}). */
    static final int REASON_MAX_LENGTH = 500;

    private final DispatchOfferResponses responses;
    private final DispatchIdempotency idempotency;

    DispatchOfferController(DispatchOfferResponses responses, DispatchIdempotency idempotency) {
        this.responses = responses;
        this.idempotency = idempotency;
    }

    /** {@code getCurrentDispatchOffer} : 200 et la proposition en attente du chauffeur (schéma {@code DispatchOffer}), 204 sinon. */
    @GetMapping("/api/v1/dispatch/offers/current")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<DispatchOfferView> getCurrentDispatchOffer() {
        UUID driverId = DispatchActor.requiredUserId();
        CallingTablet tablet = CallingTablet.required();
        return responses.current(driverId, tablet.vehicleId())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** {@code acceptDispatchOffer} : 200 et la course attribuée au chauffeur, au statut {@code ACCEPTEE} (schéma {@code Ride}). */
    @PostMapping("/api/v1/dispatch/offers/{offerId}/accept")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> acceptDispatchOffer(
            @PathVariable("offerId") UUID offerId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody(required = false) AcceptRequest request,
            HttpServletRequest http) {
        UUID driverId = DispatchActor.requiredUserId();
        CallingTablet tablet = CallingTablet.required();
        AcceptRequest accepted = request == null ? AcceptRequest.EMPTY : request;
        GeoPoint position = accepted.checkedPosition();
        Instant occurredAt = truncated(accepted.occurredAt());
        return idempotency.execute(
                new DispatchIdempotency.Call(
                        driverId,
                        idempotencyKey,
                        "acceptDispatchOffer",
                        "offerId=" + offerId + "|tabletId=" + tablet.tabletId() + "|position="
                                + (position == null ? "-" : position.lat() + "," + position.lng()) + "|occurredAt="
                                + (occurredAt == null ? "-" : occurredAt),
                        HttpStatus.OK.value(),
                        http.getRequestURI(),
                        stored -> responses.replayedAcceptance(driverId, tablet.vehicleId(), offerId),
                        ride -> JsonNodeFactory.instance.objectNode().set("id", ride.path("id"))),
                () -> responses.accept(driverId, tablet.vehicleId(), offerId, occurredAt));
    }

    /** {@code declineDispatchOffer} : 200 et la proposition refusée (schéma {@code DispatchOffer}, statut {@code DECLINED}). */
    @PostMapping("/api/v1/dispatch/offers/{offerId}/decline")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> declineDispatchOffer(
            @PathVariable("offerId") UUID offerId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody(required = false) DeclineRequest request,
            HttpServletRequest http) {
        UUID driverId = DispatchActor.requiredUserId();
        CallingTablet tablet = CallingTablet.required();
        DeclineRequest declined = request == null ? DeclineRequest.EMPTY : request;
        String reason = declined.checkedReason();
        Instant occurredAt = truncated(declined.occurredAt());
        return idempotency.execute(
                new DispatchIdempotency.Call(
                        driverId,
                        idempotencyKey,
                        "declineDispatchOffer",
                        "offerId=" + offerId + "|tabletId=" + tablet.tabletId() + "|reason="
                                + (reason == null ? "-" : reason) + "|occurredAt="
                                + (occurredAt == null ? "-" : occurredAt),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> responses.decline(driverId, tablet.vehicleId(), offerId));
    }

    /** Heure du geste reçue, tronquée à la milliseconde comme dans le module Courses ; {@code null} reste. */
    private static Instant truncated(Instant value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MILLIS);
    }

    /** Schéma {@code Point} reçu ; nombres facultatifs ici pour distinguer un champ absent. */
    record PointBody(Double lat, Double lng) {

        @Override
        public String toString() {
            return "Point[coordonnées masquées]";
        }
    }

    /**
     * Corps {@code RideTransition} de {@code acceptDispatchOffer} (facultatif) : position de l'appareil et heure du geste.
     * Porte une position : aucun {@code toString()} ne montre de coordonnée.
     */
    record AcceptRequest(PointBody position, Instant occurredAt) {

        static final AcceptRequest EMPTY = new AcceptRequest(null, null);

        /**
         * Position contrôlée (schéma {@code Point} : latitude de -90 à 90, longitude de -180 à 180, nombres finis), ou
         * {@code null} si elle est absente.
         *
         * @throws DispatchException {@code 400 VALIDATION_ERROR} sur le champ en cause
         */
        GeoPoint checkedPosition() {
            if (position == null) {
                return null;
            }
            if (position.lat() == null) {
                throw DispatchException.invalid("position.lat", "Le champ position.lat est obligatoire.");
            }
            if (position.lng() == null) {
                throw DispatchException.invalid("position.lng", "Le champ position.lng est obligatoire.");
            }
            if (!GeoPoint.isLatitude(position.lat())) {
                throw DispatchException.invalid(
                        "position.lat", "La latitude doit être un nombre compris entre -90 et 90.");
            }
            if (!GeoPoint.isLongitude(position.lng())) {
                throw DispatchException.invalid(
                        "position.lng", "La longitude doit être un nombre compris entre -180 et 180.");
            }
            return new GeoPoint(position.lat(), position.lng());
        }

        @Override
        public String toString() {
            return "AcceptRequest[position masquée, occurredAt=" + occurredAt + "]";
        }
    }

    /**
     * Corps {@code DispatchOfferDecline} de {@code declineDispatchOffer} (facultatif) : motif libre et heure du geste. Le
     * motif est un texte libre : aucun {@code toString()} ne le montre.
     */
    record DeclineRequest(String reason, Instant occurredAt) {

        static final DeclineRequest EMPTY = new DeclineRequest(null, null);

        /**
         * Motif contrôlé : 500 caractères au plus ({@code maxLength} du contrat) ; un motif vide vaut un motif absent.
         *
         * @throws DispatchException {@code 400 VALIDATION_ERROR} sur {@code reason}
         */
        String checkedReason() {
            if (reason != null && reason.codePointCount(0, reason.length()) > REASON_MAX_LENGTH) {
                throw DispatchException.invalid(
                        "reason", "Le motif ne peut pas dépasser " + REASON_MAX_LENGTH + " caractères.");
            }
            return reason == null || reason.isBlank() ? null : reason;
        }

        @Override
        public String toString() {
            return "DeclineRequest[motif masqué, occurredAt=" + occurredAt + "]";
        }
    }
}
