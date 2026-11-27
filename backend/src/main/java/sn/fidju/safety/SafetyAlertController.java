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
 * Route du bouton d'alerte (tag {@code safety} du contrat, L1-SAF-01, partie 1) : {@code triggerSafetyAlert}. Le rôle
 * reprend l'extension {@code x-roles} de l'opération ; il est aussi vérifié par le filtre de sécurité, avant toute
 * lecture de la requête ({@code SecurityConfiguration}). Les erreurs de lecture de la requête sont rendues par
 * {@link SafetyProblemHandler} ; les refus métier (404, 409), rendus et mémorisés avec la clé d'idempotence par
 * {@link SafetyIdempotency}.
 */
@RestController
class SafetyAlertController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code triggerSafetyAlert} : ni le back-office, ni {@code TABLET}. */
    static final String TRIGGER_ROLES = "hasAnyRole('PASSENGER', 'DRIVER')";

    private final SafetyAlertService alerts;
    private final SafetyIdempotency idempotency;

    SafetyAlertController(SafetyAlertService alerts, SafetyIdempotency idempotency) {
        this.alerts = alerts;
        this.idempotency = idempotency;
    }

    /**
     * {@code triggerSafetyAlert} : 201 et l'alerte créée (schéma {@code Alert}), de type {@code SAFETY}, poussée au
     * back-office. Course inconnue ou dont l'appelant n'est ni le passager ni le chauffeur attribué :
     * {@code 404 RESOURCE_NOT_FOUND} ; course hors {@code ACCEPTEE}, {@code SUR_PLACE} et {@code EN_COURSE} :
     * {@code 409 RIDE_NOT_ACTIVE}. Le corps est contrôlé avant la clé d'idempotence (rien n'est mémorisé pour une
     * requête invalide) ; l'empreinte mémorisée avec la clé comprend la course, la position et l'heure du geste.
     */
    @PostMapping("/api/v1/safety/alerts")
    @PreAuthorize(TRIGGER_ROLES)
    public ResponseEntity<JsonNode> triggerSafetyAlert(
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody SafetyAlertBody body,
            HttpServletRequest http) {
        SafetyCaller caller = SafetyCaller.current();
        SafetyAlertOrder order = SafetyRules.order(body);
        return idempotency.execute(
                new SafetyIdempotency.Call(
                        caller.userId(),
                        idempotencyKey,
                        "triggerSafetyAlert",
                        SafetyRules.fingerprint(order),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI(),
                        stored -> SafetyRules.replayedFor(caller, stored)),
                () -> alerts.trigger(caller, order));
    }
}
