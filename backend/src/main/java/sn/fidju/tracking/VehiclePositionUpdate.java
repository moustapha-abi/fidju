package sn.fidju.tracking;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.shared.GeoPoint;

/**
 * Position en service d'un véhicule, transmise aux {@link VehiclePositionObserver} après l'enregistrement d'un lot
 * ({@code docs/conception/evenements-modules.md}, section 3.4) : le point en service le plus récent du lot, s'il est
 * plus récent que la dernière position en service connue du véhicule (même règle que {@code VEHICLE_POSITION}).
 *
 * <p>Ni vitesse ni précision : le module {@code ride} n'en a pas l'usage (minimisation, {@code websocket.md},
 * section 3.5). Donnée de position : {@link #toString()} ne montre ni le point ni le cap.
 *
 * @param vehicleId véhicule qui a envoyé la position
 * @param shiftId service sous lequel le lot a été envoyé (le service du lot, pas forcément le service ouvert du
 *     véhicule : un lot renvoyé après une coupure peut porter sur un service fermé)
 * @param recordedAt heure de mesure du point
 * @param point position
 * @param headingDegrees cap en degrés, {@code null} si la tablette ne l'a pas envoyé
 */
public record VehiclePositionUpdate(
        UUID vehicleId, UUID shiftId, Instant recordedAt, GeoPoint point, Double headingDegrees) {

    public VehiclePositionUpdate {
        Objects.requireNonNull(vehicleId, "vehicleId");
        Objects.requireNonNull(shiftId, "shiftId");
        Objects.requireNonNull(recordedAt, "recordedAt");
        Objects.requireNonNull(point, "point");
    }

    /** Ni coordonnée ni cap dans un journal. */
    @Override
    public String toString() {
        return "VehiclePositionUpdate[vehicleId=" + vehicleId + ", shiftId=" + shiftId + ", coordonnées masquées]";
    }
}
