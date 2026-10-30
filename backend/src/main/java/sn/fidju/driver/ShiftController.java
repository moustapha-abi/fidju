package sn.fidju.driver;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.driver.ShiftService.ShiftFilter;
import sn.fidju.driver.ShiftViews.Shift;
import sn.fidju.driver.ShiftViews.ShiftPage;

/**
 * Routes des services (tag {@code driver} du contrat) : {@code openShift}, {@code getCurrentShift},
 * {@code closeShift} et {@code listShifts}. Les rôles reprennent l'extension {@code x-roles} de chaque opération. Les
 * erreurs sont rendues par {@link DriverProblemHandler} ; celles d'{@code openShift} et de {@code closeShift} sont
 * mémorisées avec la clé d'idempotence par {@link ShiftIdempotency}.
 *
 * <p>{@code Idempotency-Key} est obligatoire sur {@code openShift} et {@code closeShift} (rôle {@code DRIVER}) :
 * absent, {@code 400 IDEMPOTENCY_KEY_MISSING} ; pas un UUID, {@code 400 VALIDATION_ERROR}. Les corps sont contrôlés
 * avant la clé d'idempotence : un corps invalide reçoit {@code 400 VALIDATION_ERROR} sans rien mémoriser.
 */
@RestController
class ShiftController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} d'{@code openShift}, {@code getCurrentShift} et {@code closeShift}. */
    static final String DRIVER_ROLE = "hasRole('DRIVER')";

    /** {@code x-roles} de {@code listShifts}. */
    static final String LIST_ROLES = "hasAnyRole('OPERATOR', 'FLEET_MANAGER', 'ADMIN')";

    private final ShiftService shifts;
    private final ShiftIdempotency idempotency;

    ShiftController(ShiftService shifts, ShiftIdempotency idempotency) {
        this.shifts = shifts;
        this.idempotency = idempotency;
    }

    /** {@code openShift} : 201 et le service ouvert (schéma {@code Shift}). */
    @PostMapping("/api/v1/driver/shifts")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> openShift(
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody OpenRequest request,
            HttpServletRequest http) {
        UUID driverId = DriverActor.requiredUserId();
        UUID vehicleId = request.requiredVehicleId();
        long startKm = request.startKm();
        Instant occurredAt = ShiftRules.truncated(request.occurredAt());
        String fingerprint = vehicleId + "|" + startKm + "|" + occurredAt;
        return idempotency.execute(
                new ShiftIdempotency.Call(
                        driverId,
                        idempotencyKey,
                        "openShift",
                        fingerprint,
                        HttpStatus.CREATED.value(),
                        http.getRequestURI()),
                () -> shifts.open(driverId, vehicleId, startKm, occurredAt));
    }

    /** {@code getCurrentShift} : 200 et le service ouvert, 204 sans service ouvert. */
    @GetMapping("/api/v1/driver/shifts/current")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<Shift> getCurrentShift() {
        UUID driverId = DriverActor.requiredUserId();
        return shifts.current(driverId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** {@code closeShift} : 200 et le récapitulatif (schéma {@code ShiftSummary}). */
    @PostMapping("/api/v1/driver/shifts/{shiftId}/close")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> closeShift(
            @PathVariable("shiftId") UUID shiftId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody CloseRequest request,
            HttpServletRequest http) {
        UUID driverId = DriverActor.requiredUserId();
        long endKm = request.endKm();
        Instant occurredAt = ShiftRules.truncated(request.occurredAt());
        String fingerprint = shiftId + "|" + endKm + "|" + occurredAt;
        return idempotency.execute(
                new ShiftIdempotency.Call(
                        driverId,
                        idempotencyKey,
                        "closeShift",
                        fingerprint,
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> shifts.close(driverId, shiftId, endKm, occurredAt));
    }

    /** {@code listShifts} : heure d'ouverture décroissante (schéma {@code ShiftPage}). */
    @GetMapping("/api/v1/shifts")
    @PreAuthorize(LIST_ROLES)
    public ShiftPage listShifts(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "status", required = false) ShiftStatus status,
            @RequestParam(name = "driverId", required = false) UUID driverId,
            @RequestParam(name = "vehicleId", required = false) UUID vehicleId,
            @RequestParam(name = "from", required = false) Instant from,
            @RequestParam(name = "to", required = false) Instant to) {
        ShiftFilter filter = new ShiftFilter(
                status, driverId, vehicleId, ShiftRules.truncated(from), ShiftRules.truncated(to));
        return shifts.list(filter, cursor, limit);
    }

    /** Corps {@code ShiftOpen}. */
    record OpenRequest(UUID vehicleId, Long startOdometerKm, Instant occurredAt) {

        UUID requiredVehicleId() {
            if (vehicleId == null) {
                throw DriverException.invalid("vehicleId", "Le champ vehicleId est obligatoire.");
            }
            return vehicleId;
        }

        long startKm() {
            return ShiftRules.odometerKm("startOdometerKm", startOdometerKm);
        }
    }

    /** Corps {@code ShiftClose}. */
    record CloseRequest(Long endOdometerKm, Instant occurredAt) {

        long endKm() {
            return ShiftRules.odometerKm("endOdometerKm", endOdometerKm);
        }
    }
}
