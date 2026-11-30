package sn.fidju.safety;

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

/**
 * Route de notation (tag {@code safety} du contrat, L1-SAF-02, partie 1) : {@code rateRide}. Le rôle reprend
 * l'extension {@code x-roles} de l'opération ; il est aussi vérifié par le filtre de sécurité, avant toute lecture de la
 * requête ({@code SecurityConfiguration}). Les erreurs de lecture de la requête sont rendues par
 * {@link SafetyProblemHandler} ; les refus métier (404, 409), rendus et mémorisés avec la clé d'idempotence par
 * {@link SafetyIdempotency}.
 */
@RestController
class SafetyRatingController {

    /** {@code x-roles} de {@code rateRide} : ni le back-office, ni {@code TABLET}. */
    static final String RATE_ROLES = "hasAnyRole('PASSENGER', 'DRIVER')";

    private final SafetyRatingService ratings;
    private final SafetyIdempotency idempotency;

    SafetyRatingController(SafetyRatingService ratings, SafetyIdempotency idempotency) {
        this.ratings = ratings;
        this.idempotency = idempotency;
    }

    /**
     * {@code rateRide} : 201 et la note enregistrée (schéma {@code Rating}). Course inconnue ou dont l'appelant n'est ni
     * le passager ni le chauffeur attribué : {@code 404 RESOURCE_NOT_FOUND} ; course hors {@code TERMINEE} et
     * {@code PAYEE} : {@code 409 RIDE_NOT_FINISHED} ; note déjà donnée : {@code 409 RATING_ALREADY_SUBMITTED}. Le corps
     * est contrôlé avant la clé d'idempotence (rien n'est mémorisé pour une requête invalide) ; l'empreinte mémorisée
     * avec la clé comprend la course, la note et le commentaire. Un rejeu de la même clé et du même corps rend la même
     * réponse sans seconde note.
     */
    @PostMapping("/api/v1/safety/ratings")
    @PreAuthorize(RATE_ROLES)
    public ResponseEntity<JsonNode> rateRide(
            @RequestHeader(name = SafetyAlertController.IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody SafetyRatingBody body,
            HttpServletRequest http) {
        SafetyCaller caller = SafetyCaller.current();
        SafetyRatingOrder order = SafetyRatingRules.order(body);
        return idempotency.execute(
                new SafetyIdempotency.Call(
                        caller.userId(),
                        idempotencyKey,
                        "rateRide",
                        SafetyRatingRules.fingerprint(order),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI(),
                        stored -> SafetyRules.replayedFor(caller, stored)),
                () -> ratings.rate(caller, order));
    }
}
