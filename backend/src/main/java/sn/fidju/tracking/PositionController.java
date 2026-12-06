package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.CallingTablet;

/**
 * Route d'envoi des positions (tag {@code tracking} du contrat) : {@code submitPositions}, réalisée en service seulement
 * (L1-TRK-01, partie 1). Les erreurs sont rendues par {@link PositionProblemHandler} ; les refus métier sont mémorisés
 * avec la clé d'idempotence par {@link PositionIdempotency}.
 *
 * <p><strong>Rôles</strong> : le contrat ouvre la route à {@code DRIVER} et {@code TABLET}. Seul {@code DRIVER} est
 * réalisé. L'identité de la tablette est décidée (ADR 0040) et contrôlée à l'entrée par la sécurité du cœur, mais
 * l'envoi hors service sous l'identité de la tablette reste à réaliser (suite de L1-TRK-01) : un jeton {@code TABLET},
 * une fois passés les contrôles d'entrée, est refusé en {@code 403 FORBIDDEN}, par le filtre de sécurité puis par
 * {@code @PreAuthorize}.
 *
 * <p><strong>Tablette appelante</strong> : le véhicule des points est celui de la tablette résolue d'après le jeton
 * ({@link CallingTablet}), jamais un véhicule envoyé par l'app.
 *
 * <p>{@code Idempotency-Key} est obligatoire : absent, {@code 400 IDEMPOTENCY_KEY_MISSING} ; pas un UUID,
 * {@code 400 VALIDATION_ERROR}. La forme du corps est contrôlée avant la clé d'idempotence ({@code shiftId} absent, lot
 * absent ou vide : {@code 400 VALIDATION_ERROR}, rien n'est mémorisé) ; les points eux-mêmes sont contrôlés un à un par
 * le service, qui rejette chacun à part.
 */
@RestController
class PositionController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** Rôles réalisés de {@code submitPositions} : {@code DRIVER} seulement ({@code TABLET} pas encore, voir la classe). */
    static final String SUBMIT_ROLES = "hasRole('DRIVER')";

    private final PositionService positions;
    private final PositionIdempotency idempotency;

    PositionController(PositionService positions, PositionIdempotency idempotency) {
        this.positions = positions;
        this.idempotency = idempotency;
    }

    /** {@code submitPositions} : 200 et le bilan du lot (schéma {@code PositionBatchResult}). */
    @PostMapping("/api/v1/tracking/positions")
    @PreAuthorize(SUBMIT_ROLES)
    public ResponseEntity<JsonNode> submitPositions(
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody BatchRequest request,
            HttpServletRequest http) {
        UUID driverId = TrackingActor.requiredUserId();
        // Tablette et véhicule appelants déduits du jeton (règle « Tablette appelante ») ; le corps ne les désigne pas.
        CallingTablet tablet = CallingTablet.required();
        PositionBatch batch = request.toDriverBatch();
        return idempotency.execute(
                new PositionIdempotency.Call(
                        driverId,
                        idempotencyKey,
                        "submitPositions",
                        // L'identifiant de la tablette appelante entre dans l'empreinte (contrat, « Tablette appelante
                        // et idempotence ») : la même clé rejouée depuis une autre tablette est une clé réutilisée.
                        "tablet=" + tablet.tabletId() + "\n" + batch.fingerprint(),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> positions.submitAsDriver(driverId, tablet, batch));
    }

    /** Corps {@code PositionBatch}. */
    record BatchRequest(UUID shiftId, List<PointRequest> points) {

        /**
         * Lot sous le rôle {@code DRIVER} : {@code shiftId} obligatoire, au moins un point ; un point {@code null} dans
         * la liste reste un point (rejeté plus loin en {@code INVALID_POINT}).
         *
         * @throws PositionException {@code VALIDATION_ERROR} sur {@code shiftId} ou {@code points}
         */
        PositionBatch toDriverBatch() {
            if (shiftId == null) {
                throw PositionException.invalid("shiftId", "Le champ shiftId est obligatoire en service.");
            }
            if (points == null || points.isEmpty()) {
                throw PositionException.invalid("points", "Le lot doit contenir au moins un point.");
            }
            List<SubmittedPoint> submitted = new ArrayList<>(points.size());
            for (int index = 0; index < points.size(); index++) {
                PointRequest point = points.get(index);
                submitted.add(point == null
                        ? new SubmittedPoint(index, null, null, null, null, null, null, null)
                        : point.toSubmitted(index));
            }
            return new PositionBatch(shiftId, submitted);
        }

        /** Ni coordonnée ni heure de mesure dans un journal. */
        @Override
        public String toString() {
            return "PositionBatch[shiftId=" + shiftId + ", points=" + (points == null ? 0 : points.size()) + "]";
        }
    }

    /**
     * Corps {@code PositionPoint}. {@code source} est facultative (contrat 3.0.0) : absente, elle vaut {@code TABLET}.
     * L'heure de mesure est tronquée à la milliseconde (ADR 0015, point 2).
     */
    record PointRequest(
            Instant recordedAt,
            LatLng point,
            PositionSource source,
            Double speedMetersPerSecond,
            Double headingDegrees,
            Double accuracyMeters) {

        SubmittedPoint toSubmitted(int index) {
            return new SubmittedPoint(
                    index,
                    PositionRules.truncated(recordedAt),
                    point == null ? null : point.lat(),
                    point == null ? null : point.lng(),
                    source,
                    speedMetersPerSecond,
                    headingDegrees,
                    accuracyMeters);
        }

        @Override
        public String toString() {
            return "PositionPoint[source=" + source + ", coordonnées masquées]";
        }
    }

    /** Corps {@code Point}. */
    record LatLng(Double lat, Double lng) {

        @Override
        public String toString() {
            return "Point[coordonnées masquées]";
        }
    }
}
