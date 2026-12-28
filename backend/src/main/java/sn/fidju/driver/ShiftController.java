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
import sn.fidju.driver.ShiftViews.ShiftSummary;
import sn.fidju.shared.CallingTablet;

/**
 * Routes des services (tag {@code driver} du contrat) : {@code openShift}, {@code getCurrentShift},
 * {@code closeShift}, {@code closeShiftByManager}, {@code listShifts} et {@code getShiftSummary}. Les rôles reprennent l'extension {@code x-roles} de chaque opération. Les
 * erreurs sont rendues par {@link DriverProblemHandler} ; celles d'{@code openShift} et de {@code closeShift} sont
 * mémorisées avec la clé d'idempotence par {@link ShiftIdempotency}.
 *
 * <p><strong>Tablette appelante</strong> (contrat 3.2.0, ADR 0040, point 5) : les routes du chauffeur s'appuient sur la
 * tablette résolue d'après le jeton ({@link CallingTablet}, posée par la sécurité du cœur après ses contrôles
 * d'entrée), jamais sur un véhicule envoyé par l'app. {@code openShift} ouvre le service sur le véhicule de la tablette ;
 * {@code closeShift} et {@code getCurrentShift} ne voient que le service sur ce véhicule.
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

    /** {@code x-roles} de {@code closeShiftByManager} (ADR 0021) : le gestionnaire de flotte seul, pas {@code ADMIN}. */
    static final String MANAGER_CLOSE_ROLE = "hasRole('FLEET_MANAGER')";

    /** {@code x-roles} de {@code listShifts}. */
    static final String LIST_ROLES = "hasAnyRole('OPERATOR', 'FLEET_MANAGER', 'ADMIN')";

    /** {@code x-roles} de {@code getShiftSummary}. */
    static final String SUMMARY_ROLES = "hasAnyRole('DRIVER', 'FLEET_MANAGER', 'ADMIN')";

    private final ShiftService shifts;
    private final ShiftSummaries summaries;
    private final ShiftIdempotency idempotency;

    ShiftController(ShiftService shifts, ShiftSummaries summaries, ShiftIdempotency idempotency) {
        this.shifts = shifts;
        this.summaries = summaries;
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
        // Véhicule de la tablette appelante (règle « Tablette appelante ») : jamais un champ du corps.
        CallingTablet tablet = CallingTablet.required();
        long startKm = request.startKm();
        Instant occurredAt = ShiftRules.truncated(request.occurredAt());
        // L'identifiant de la tablette appelante entre dans l'empreinte (contrat, « Tablette appelante et
        // idempotence ») : la même clé rejouée depuis une autre tablette reçoit 422 IDEMPOTENCY_KEY_REUSED.
        String fingerprint = "tablet=" + tablet.tabletId() + "|" + startKm + "|" + occurredAt;
        return idempotency.execute(
                new ShiftIdempotency.Call(
                        driverId,
                        idempotencyKey,
                        "openShift",
                        fingerprint,
                        HttpStatus.CREATED.value(),
                        http.getRequestURI()),
                () -> shifts.open(driverId, tablet, startKm, occurredAt));
    }

    /** {@code getCurrentShift} : 200 et le service ouvert, 204 sans service ouvert. */
    @GetMapping("/api/v1/driver/shifts/current")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<Shift> getCurrentShift() {
        UUID driverId = DriverActor.requiredUserId();
        return shifts.current(driverId, CallingTablet.required())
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
        CallingTablet tablet = CallingTablet.required();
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
                () -> shifts.close(driverId, tablet, shiftId, endKm, occurredAt));
    }

    /**
     * {@code closeShiftByManager} (ADR 0021, contrat 3.27.0) : 200 et le récapitulatif (schéma {@code ShiftSummary}),
     * rôle {@code FLEET_MANAGER} seul. {@code Idempotency-Key} est facultatif : présent, la réponse (succès ou refus
     * métier) est mémorisée par {@link ShiftIdempotency}, rattachée au gestionnaire appelant ; l'empreinte comprend
     * l'opération, le service et le kilométrage de fin, donc la même clé sur un autre service, une autre opération ou
     * avec un autre corps reçoit {@code 422 IDEMPOTENCY_KEY_REUSED}. Le corps ne porte ni heure de fin ni motif : un
     * champ {@code occurredAt} envoyé est ignoré, l'heure de fin est celle de la réception.
     */
    @PostMapping("/api/v1/shifts/{shiftId}/close")
    @PreAuthorize(MANAGER_CLOSE_ROLE)
    public ResponseEntity<?> closeShiftByManager(
            @PathVariable("shiftId") UUID shiftId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody ManagerCloseRequest request,
            HttpServletRequest http) {
        UUID managerId = DriverActor.requiredUserId();
        long endKm = request.endKm();
        if (idempotencyKey == null) {
            return ResponseEntity.ok(shifts.closeByManager(managerId, shiftId, endKm));
        }
        String fingerprint = "shiftId=" + shiftId + "|endOdometerKm=" + endKm;
        return idempotency.execute(
                new ShiftIdempotency.Call(
                        managerId,
                        idempotencyKey,
                        "closeShiftByManager",
                        fingerprint,
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> shifts.closeByManager(managerId, shiftId, endKm));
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

    /**
     * {@code getShiftSummary} : récapitulatif d'un service, ouvert ou fermé (schéma {@code ShiftSummary}). Le chauffeur
     * ne voit que ses propres services, et seulement ceux sur le véhicule de la tablette appelante (règle « Tablette
     * appelante », comme {@code getCashHandover}) ; un service inconnu ou hors de ce périmètre reçoit
     * {@code 404 RESOURCE_NOT_FOUND}.
     */
    @GetMapping("/api/v1/shifts/{shiftId}/summary")
    @PreAuthorize(SUMMARY_ROLES)
    public ShiftSummary getShiftSummary(@PathVariable("shiftId") UUID shiftId) {
        return summaries.find(shiftId, CashHandoverReader.ofCurrentRequest())
                .orElseThrow(() -> new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Service inconnu."));
    }

    /**
     * Corps {@code ShiftOpen}. Pas de véhicule : un champ {@code vehicleId} encore envoyé par une ancienne version de
     * l'app est ignoré (non lu), et ne sert jamais à choisir le véhicule (contrat 3.2.0, {@code openShift}).
     */
    record OpenRequest(Long startOdometerKm, Instant occurredAt) {

        long startKm() {
            return ShiftRules.odometerKm("startOdometerKm", startOdometerKm);
        }
    }

    /** Corps {@code ShiftManagerClose} : le seul champ est le kilométrage de fin. */
    record ManagerCloseRequest(Long endOdometerKm) {

        long endKm() {
            return ShiftRules.odometerKm("endOdometerKm", endOdometerKm);
        }
    }

    /** Corps {@code ShiftClose}. */
    record CloseRequest(Long endOdometerKm, Instant occurredAt) {

        long endKm() {
            return ShiftRules.odometerKm("endOdometerKm", endOdometerKm);
        }
    }
}
