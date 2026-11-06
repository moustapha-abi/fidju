package sn.fidju.tracking;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes de lecture des alertes (tag {@code tracking} du contrat, L1-TRK-02, partie 1) : {@code listAlerts} et
 * {@code getAlert}. Lecture seule, sans en-tête {@code Idempotency-Key}. Les rôles reprennent l'extension
 * {@code x-roles} de chaque opération ; les types d'alerte restreints sont filtrés par rôle dans le service
 * ({@link AlertVisibility}). Les erreurs sont rendues par {@link AlertProblemHandler}. {@code acknowledgeAlert} viendra
 * avec la partie suivante.
 */
@RestController
@RequestMapping("/api/v1/alerts")
class AlertController {

    /** {@code x-roles} de {@code listAlerts} et {@code getAlert}. */
    static final String READ_ROLES = "hasAnyRole('OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')";

    private final AlertService alerts;

    AlertController(AlertService alerts) {
        this.alerts = alerts;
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
