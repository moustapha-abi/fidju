package sn.fidju.fleet;

import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes des entretiens réalisés (tag {@code fleet} du contrat, L1-FLT-02) : {@code listMaintenanceRecords} et
 * {@code recordMaintenance}. Les deux opérations ont les mêmes {@code x-roles} : {@code FLEET_MANAGER} et
 * {@code ADMIN}, vérifiés par le filtre de sécurité avant toute lecture de la requête, puis par {@code @PreAuthorize}.
 * Les erreurs sont rendues par {@link FleetProblemHandler}.
 *
 * <p>L'en-tête {@code Idempotency-Key}, facultatif, est lu et contrôlé (UUID) mais pas encore mémorisé, comme sur les
 * autres routes du module, faute du mécanisme commun d'idempotence (issue #115) : voir {@code backend/README.md},
 * « Module Flotte ».
 */
@RestController
@RequestMapping("/api/v1/maintenance-records")
class MaintenanceRecordController {

    /** {@code x-roles} des deux opérations. */
    static final String ROLES = "hasAnyRole('FLEET_MANAGER', 'ADMIN')";

    private final MaintenanceRecordService maintenance;

    MaintenanceRecordController(MaintenanceRecordService maintenance) {
        this.maintenance = maintenance;
    }

    /** {@code listMaintenanceRecords} : date de réalisation décroissante. */
    @GetMapping
    @PreAuthorize(ROLES)
    public FleetPage<MaintenanceRecord> listMaintenanceRecords(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "vehicleId", required = false) UUID vehicleId,
            @RequestParam(name = "maintenancePlanId", required = false) UUID maintenancePlanId,
            @RequestParam(name = "from", required = false) Instant from,
            @RequestParam(name = "to", required = false) Instant to) {
        return maintenance.listMaintenanceRecords(vehicleId, maintenancePlanId, from, to, cursor, limit);
    }

    /** {@code recordMaintenance} : 201 et l'entretien enregistré. */
    @PostMapping
    @PreAuthorize(ROLES)
    public ResponseEntity<MaintenanceRecord> recordMaintenance(
            @RequestHeader(name = VehicleController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody CreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(maintenance.recordMaintenance(request.toNewRecord()));
    }

    /**
     * Corps {@code MaintenanceRecordCreate}. Les champs fixés par le serveur ({@code id}, {@code recordedBy},
     * {@code createdAt}) ne sont pas des champs du schéma : envoyés dans le corps, ils sont ignorés.
     *
     * <p>{@link #toString()} masque la description, qui n'entre jamais dans les journaux.
     */
    record CreateRequest(
            UUID vehicleId, UUID maintenancePlanId, Instant performedAt, Long odometerKm, String description) {

        NewMaintenanceRecord toNewRecord() {
            return new NewMaintenanceRecord(vehicleId, maintenancePlanId, performedAt, odometerKm, description);
        }

        @Override
        public String toString() {
            return "CreateRequest[vehicleId=" + vehicleId + ", maintenancePlanId=" + maintenancePlanId
                    + ", performedAt=" + performedAt + ", odometerKm=" + odometerKm + ", description=***]";
        }
    }
}
