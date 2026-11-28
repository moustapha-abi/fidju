package sn.fidju.fleet;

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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes des relevés de kilométrage d'un véhicule (tag {@code fleet} du contrat, L1-FLT-02) :
 * {@code listOdometerReadings}, {@code recordOdometerReading} et {@code correctOdometerReading}. Les rôles reprennent
 * l'extension {@code x-roles} de chaque opération ; le filtre de sécurité réserve déjà {@code /api/v1/vehicles/**} aux
 * rôles du back-office. Les erreurs sont rendues par {@link FleetProblemHandler}.
 *
 * <p>L'en-tête {@code Idempotency-Key}, facultatif, est lu et contrôlé (UUID) mais pas encore mémorisé, comme sur les
 * autres routes du module (issue #115) : voir {@code backend/README.md}, « Relevés de kilométrage ».
 */
@RestController
@RequestMapping("/api/v1/vehicles/{vehicleId}/odometer-readings")
class OdometerReadingController {

    /** {@code x-roles} de {@code listOdometerReadings} et {@code recordOdometerReading}. */
    static final String ROLES = "hasAnyRole('FLEET_MANAGER', 'ADMIN')";

    /** {@code x-roles} de {@code correctOdometerReading} : le gestionnaire de flotte seul. */
    static final String CORRECTION_ROLES = "hasRole('FLEET_MANAGER')";

    private final OdometerReadingService odometer;

    OdometerReadingController(OdometerReadingService odometer) {
        this.odometer = odometer;
    }

    /** {@code listOdometerReadings} : heure du relevé décroissante. */
    @GetMapping
    @PreAuthorize(ROLES)
    public FleetPage<OdometerReading> listOdometerReadings(
            @PathVariable("vehicleId") UUID vehicleId,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "from", required = false) Instant from,
            @RequestParam(name = "to", required = false) Instant to) {
        return odometer.listOdometerReadings(vehicleId, from, to, cursor, limit);
    }

    /** {@code recordOdometerReading} : 201 et le relevé enregistré. */
    @PostMapping
    @PreAuthorize(ROLES)
    public ResponseEntity<OdometerReading> recordOdometerReading(
            @PathVariable("vehicleId") UUID vehicleId,
            @RequestHeader(name = VehicleController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody CreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(odometer.recordOdometerReading(vehicleId, request.toNewReading()));
    }

    /** {@code correctOdometerReading} : 201, le relevé invalidé, son remplacement et le kilométrage du véhicule. */
    @PostMapping("/{odometerReadingId}/correction")
    @PreAuthorize(CORRECTION_ROLES)
    public ResponseEntity<OdometerReadingCorrection> correctOdometerReading(
            @PathVariable("vehicleId") UUID vehicleId,
            @PathVariable("odometerReadingId") UUID odometerReadingId,
            @RequestHeader(name = VehicleController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody CorrectionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(odometer.correctOdometerReading(
                        vehicleId, odometerReadingId, request.odometerKm(), request.reason()));
    }

    /**
     * Corps {@code OdometerReadingCreate}. Les champs fixés par le serveur ({@code id}, {@code source},
     * {@code status}, {@code recordedBy}) ne sont pas des champs du schéma : envoyés dans le corps, ils sont ignorés.
     *
     * <p>{@link #toString()} masque la note, qui n'entre jamais dans les journaux.
     */
    record CreateRequest(Long odometerKm, String note, Instant recordedAt) {

        NewOdometerReading toNewReading() {
            return new NewOdometerReading(odometerKm, note, recordedAt);
        }

        @Override
        public String toString() {
            return "CreateRequest[odometerKm=" + odometerKm + ", note=" + (note == null ? null : "***")
                    + ", recordedAt=" + recordedAt + "]";
        }
    }

    /**
     * Corps {@code OdometerReadingCorrectionCreate}. {@link #toString()} masque le motif, qui n'entre jamais dans les
     * journaux.
     */
    record CorrectionRequest(Long odometerKm, String reason) {

        @Override
        public String toString() {
            return "CorrectionRequest[odometerKm=" + odometerKm + ", reason=" + (reason == null ? null : "***") + "]";
        }
    }
}
