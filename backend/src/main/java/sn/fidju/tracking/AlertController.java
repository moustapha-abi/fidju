package sn.fidju.tracking;

import jakarta.servlet.http.HttpServletRequest;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes des alertes (tag {@code tracking} du contrat, L1-TRK-02) : {@code listAlerts} et {@code getAlert}, en lecture
 * seule et sans en-tête {@code Idempotency-Key} ; {@code acknowledgeAlert}, accusé de réception. Les rôles reprennent
 * l'extension {@code x-roles} de chaque opération ; les types d'alerte restreints sont filtrés par rôle dans le service
 * ({@link AlertVisibility}). Les erreurs sont rendues par {@link AlertProblemHandler}, et par {@link AlertIdempotency}
 * pour un accusé de réception qui porte une clé.
 */
@RestController
@RequestMapping("/api/v1/alerts")
class AlertController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code listAlerts} et {@code getAlert}. */
    static final String READ_ROLES = "hasAnyRole('OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')";

    /** {@code x-roles} de {@code acknowledgeAlert} : sans {@code SUPPORT}. */
    static final String ACKNOWLEDGE_ROLES = "hasAnyRole('OPERATOR', 'FLEET_MANAGER', 'ADMIN')";

    private final AlertService alerts;
    private final AlertIdempotency idempotency;

    AlertController(AlertService alerts, AlertIdempotency idempotency) {
        this.alerts = alerts;
        this.idempotency = idempotency;
    }

    /**
     * {@code acknowledgeAlert} : 200 et l'alerte accusée (schéma {@code Alert}). Le corps ({@code AlertAcknowledgement})
     * est facultatif ; il est contrôlé avant la clé d'idempotence (commentaire trop long : {@code 400 VALIDATION_ERROR},
     * rien n'est mémorisé). {@code Idempotency-Key} facultatif : absent, la requête est traitée sans mémorisation ;
     * présent, voir {@link AlertIdempotency} (empreinte : alerte et commentaire).
     */
    @PostMapping("/{alertId}/acknowledge")
    @PreAuthorize(ACKNOWLEDGE_ROLES)
    public ResponseEntity<?> acknowledgeAlert(
            @PathVariable("alertId") UUID alertId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody(required = false) AcknowledgementRequest request,
            HttpServletRequest http) {
        AlertReader reader = AlertReader.current();
        AlertAcknowledgement acknowledgement =
                request == null ? AlertAcknowledgement.NONE : AlertAcknowledgement.of(request.comment());
        if (idempotencyKey == null) {
            return ResponseEntity.ok(alerts.acknowledge(reader, alertId, acknowledgement));
        }
        return idempotency.execute(
                new AlertIdempotency.Call(
                        reader.userId(),
                        reader.roles(),
                        idempotencyKey,
                        "acknowledgeAlert",
                        alertId,
                        "alertId=" + alertId + "|" + acknowledgement.fingerprint(),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> alerts.acknowledge(reader, alertId, acknowledgement));
    }

    /** Corps {@code AlertAcknowledgement} tel que reçu. Le commentaire est un texte libre : jamais montré. */
    record AcknowledgementRequest(String comment) {

        @Override
        public String toString() {
            return "AcknowledgementRequest[commentaire masqué]";
        }
    }

    /** {@code listAlerts} : filtres {@code status}, {@code type} (un ou plusieurs) et {@code vehicleId}. */
    @GetMapping
    @PreAuthorize(READ_ROLES)
    public Alert.Page listAlerts(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "status", required = false) List<AlertStatus> status,
            @RequestParam(name = "type", required = false) List<AlertType> type,
            @RequestParam(name = "vehicleId", required = false) UUID vehicleId) {
        return alerts.list(
                AlertReader.current(), enumSet(status, AlertStatus.class), enumSet(type, AlertType.class), vehicleId,
                cursor, limit);
    }

    /** {@code getAlert}. */
    @GetMapping("/{alertId}")
    @PreAuthorize(READ_ROLES)
    public Alert getAlert(@PathVariable("alertId") UUID alertId) {
        return alerts.get(AlertReader.current(), alertId);
    }

    private static <E extends Enum<E>> Set<E> enumSet(List<E> values, Class<E> type) {
        Set<E> set = EnumSet.noneOf(type);
        if (values != null) {
            values.stream().filter(Objects::nonNull).forEach(set::add);
        }
        return set;
    }
}
