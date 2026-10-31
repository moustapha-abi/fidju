package sn.fidju.ride;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.shared.GeoPoint;

/**
 * Routes des courses (tag {@code ride} du contrat) réalisées dans cette partie : {@code createHailedRide} et
 * {@code getRide}. Les rôles reprennent l'extension {@code x-roles} de chaque opération ; ils sont aussi vérifiés par le
 * filtre de sécurité, avant toute lecture de la requête ({@code SecurityConfiguration}). Les erreurs sont rendues par
 * {@link RideProblemHandler} ; celles de {@code createHailedRide} sont mémorisées avec la clé d'idempotence par
 * {@link RideIdempotency}.
 *
 * <p>{@code Idempotency-Key} est obligatoire sur {@code createHailedRide} (rôle {@code DRIVER}) : absent,
 * {@code 400 IDEMPOTENCY_KEY_MISSING} ; pas un UUID, {@code 400 VALIDATION_ERROR}. Le corps est contrôlé avant la clé
 * d'idempotence : un corps invalide, ou une heure d'action postérieure à l'heure du serveur, reçoit
 * {@code 400 VALIDATION_ERROR} sans rien mémoriser.
 */
@RestController
class RideController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code createHailedRide}. */
    static final String DRIVER_ROLE = "hasRole('DRIVER')";

    /** {@code x-roles} de {@code getRide}. */
    static final String READ_ROLES = "hasAnyRole('PASSENGER', 'DRIVER', 'OPERATOR', 'FLEET_MANAGER', 'SUPPORT')";

    private final RideService rides;
    private final RideIdempotency idempotency;
    private final Clock clock;

    RideController(RideService rides, RideIdempotency idempotency, Clock clock) {
        this.rides = rides;
        this.idempotency = idempotency;
        this.clock = clock;
    }

    /** {@code createHailedRide} : 201 et la course créée au statut {@code EN_COURSE} (schéma {@code Ride}). */
    @PostMapping("/api/v1/driver/hailed-rides")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> createHailedRide(
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody HailedRideRequest request,
            HttpServletRequest http) {
        UUID driverId = RideCaller.requiredUserId();
        GeoPoint pickup = RideRules.point("pickup", request.pickup());
        Place dropoff = RideRules.dropoff(request.dropoff());
        Instant occurredAt = RideRules.truncated(request.occurredAt());
        RideRules.requireNotInFuture(occurredAt, clock.instant().truncatedTo(ChronoUnit.MILLIS));
        return idempotency.execute(
                new RideIdempotency.Call(
                        driverId,
                        idempotencyKey,
                        "createHailedRide",
                        RideRules.fingerprint(pickup, dropoff, occurredAt),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI()),
                () -> rides.createHailedRide(driverId, pickup, dropoff, occurredAt));
    }

    /**
     * {@code getRide} : 200 et la course (schéma {@code Ride}). Course inconnue ou hors du périmètre de l'appelant :
     * même réponse {@code 404 RESOURCE_NOT_FOUND}, qui ne révèle pas son existence.
     */
    @GetMapping("/api/v1/rides/{rideId}")
    @PreAuthorize(READ_ROLES)
    public RideView getRide(@PathVariable("rideId") UUID rideId) {
        RideReader reader = RideCaller.reader();
        return rides.find(rideId, reader).orElseThrow(RideException::notFound);
    }
}
