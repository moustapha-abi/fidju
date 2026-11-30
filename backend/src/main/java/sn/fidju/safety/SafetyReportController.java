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
 * Route de signalement (tag {@code safety} du contrat, L1-SAF-02, partie 4) : {@code reportRideIssue}. Le rôle reprend
 * l'extension {@code x-roles} de l'opération ; il est aussi vérifié par le filtre de sécurité, avant toute lecture de la
 * requête ({@code SecurityConfiguration}). Les erreurs de lecture de la requête sont rendues par
 * {@link SafetyProblemHandler} ; les refus métier (404, 409), rendus et mémorisés avec la clé d'idempotence par
 * {@link SafetyIdempotency}.
 */
@RestController
class SafetyReportController {

    /** {@code x-roles} de {@code reportRideIssue} : ni le back-office, ni {@code TABLET}. */
    static final String REPORT_ROLES = "hasAnyRole('PASSENGER', 'DRIVER')";

    private final SafetyReportService reports;
    private final SafetyIdempotency idempotency;

    SafetyReportController(SafetyReportService reports, SafetyIdempotency idempotency) {
        this.reports = reports;
        this.idempotency = idempotency;
    }

    /**
     * {@code reportRideIssue} : 201 et le signalement enregistré (schéma {@code Report}). Course inconnue ou dont
     * l'appelant n'est ni le passager ni le chauffeur attribué : {@code 404 RESOURCE_NOT_FOUND} ; course non signalable :
     * {@code 409 RIDE_NOT_FINISHED}. Le corps est contrôlé avant la clé d'idempotence (rien n'est mémorisé pour une
     * requête invalide) ; l'empreinte mémorisée avec la clé comprend la course et la description. Un rejeu de la même clé
     * et du même corps rend la même réponse sans second signalement. La réponse ne porte que l'auteur lui-même : elle est
     * rejouée telle quelle.
     */
    @PostMapping("/api/v1/safety/reports")
    @PreAuthorize(REPORT_ROLES)
    public ResponseEntity<JsonNode> reportRideIssue(
            @RequestHeader(name = SafetyAlertController.IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody SafetyReportBody body,
            HttpServletRequest http) {
        SafetyCaller caller = SafetyCaller.current();
        SafetyReportOrder order = SafetyReportRules.order(body);
        return idempotency.execute(
                new SafetyIdempotency.Call(
                        caller.userId(),
                        idempotencyKey,
                        "reportRideIssue",
                        SafetyReportRules.fingerprint(order),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI()),
                () -> reports.report(caller, order));
    }
}
