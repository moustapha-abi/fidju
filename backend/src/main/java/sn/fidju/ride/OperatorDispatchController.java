package sn.fidju.ride;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.ride.RideViews.RidePage;

/**
 * Routes du dispatch opérateur (tag {@code dispatch} du contrat, L1-DSP-02, partie 1) : {@code listUnassignedRides} et
 * {@code assignRideManually}, {@code x-roles: [OPERATOR]} pour chacune, aussi vérifiés par le filtre de sécurité avant
 * toute lecture de la requête ({@code SecurityConfiguration}).
 *
 * <p>Elles sont servies par le module Courses : elles rendent le schéma {@code Ride} et la transition
 * {@code DISPATCH_OPERATEUR} → {@code ACCEPTEE} appartient au cycle des courses ({@code RideAssignment},
 * {@code docs/conception/evenements-modules.md}, section 3.6). Le module {@code dispatch} décide de la bascule faute de
 * chauffeur disponible.
 *
 * <p>Les erreurs sont rendues par {@link RideProblemHandler} ; celles de l'attribution sont rendues, et mémorisées avec
 * la clé d'idempotence quand elle est fournie, par {@link RideIdempotency}. {@code Idempotency-Key} est facultatif sur
 * {@code assignRideManually} (paramètre {@code IdempotencyKeyOptional} du contrat) : absent, la requête est traitée sans
 * rien mémoriser, et un renvoi après succès reçoit {@code 409 RIDE_NOT_AWAITING_OPERATOR} sans nouvelle transition.
 * Pas un UUID : {@code 400 VALIDATION_ERROR}. Le corps est contrôlé avant la clé d'idempotence.
 */
@RestController
class OperatorDispatchController {

    /** {@code x-roles} de {@code listUnassignedRides} et de {@code assignRideManually}. */
    static final String OPERATOR_ROLE = "hasRole('OPERATOR')";

    private final RideService rides;
    private final RideIdempotency idempotency;

    OperatorDispatchController(RideService rides, RideIdempotency idempotency) {
        this.rides = rides;
        this.idempotency = idempotency;
    }

    /**
     * {@code listUnassignedRides} : 200 et une page de courses {@code DISPATCH_OPERATEUR} (schéma {@code RidePage}), des
     * plus anciennes aux plus récentes.
     */
    @GetMapping("/api/v1/dispatch/unassigned-rides")
    @PreAuthorize(OPERATOR_ROLE)
    public RidePage listUnassignedRides(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit) {
        return rides.listAwaitingOperator(RideCaller.reader(), cursor, limit);
    }

    /**
     * {@code assignRideManually} : 200 et la course au statut {@code ACCEPTEE} (schéma {@code Ride}). Course inconnue :
     * {@code 404 RESOURCE_NOT_FOUND} ; course pas au statut {@code DISPATCH_OPERATEUR} :
     * {@code 409 RIDE_NOT_AWAITING_OPERATOR} ; chauffeur hors service, occupé ou sur un véhicule qui n'est pas
     * {@code ACTIVE} : {@code 409 DRIVER_NOT_AVAILABLE}. L'empreinte mémorisée avec la clé comprend la course visée et le
     * chauffeur choisi.
     */
    @PutMapping("/api/v1/dispatch/rides/{rideId}/assignment")
    @PreAuthorize(OPERATOR_ROLE)
    public ResponseEntity<JsonNode> assignRideManually(
            @PathVariable("rideId") UUID rideId,
            @RequestHeader(name = RideController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody ManualAssignmentRequest request,
            HttpServletRequest http) {
        RideReader reader = RideCaller.reader();
        UUID driverId = RideRules.manualAssignment(request);
        int ok = HttpStatus.OK.value();
        if (idempotencyKey == null) {
            return idempotency.executeWithoutKey(
                    ok, http.getRequestURI(), () -> rides.assignByOperator(rideId, reader, driverId));
        }
        return idempotency.execute(
                new RideIdempotency.Call(
                        reader.userId(),
                        idempotencyKey,
                        "assignRideManually",
                        RideRules.assignmentFingerprint(rideId, driverId),
                        ok,
                        http.getRequestURI()),
                () -> rides.assignByOperator(rideId, reader, driverId));
    }
}
