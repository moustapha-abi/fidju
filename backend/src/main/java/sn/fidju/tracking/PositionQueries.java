package sn.fidju.tracking;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.shared.GeoPoint;

/**
 * Lecture des positions en service par les autres modules ({@code docs/conception/evenements-modules.md}, section 3.4 :
 * {@code PositionQueries}). Pour l'instant, les véhicules dont la dernière position en service est dans un rayon autour
 * d'un point, que le module {@code dispatch} lit pour chercher les chauffeurs candidats à une course (dossier de
 * conception, section 6, étape 1 : « le cœur cherche en base (PostGIS) »).
 *
 * <p>Seules les positions <strong>en service</strong> en sortent : une position hors service n'est jamais rendue
 * (ADR 0011). Ce sont des positions de salariés : {@link VehiclePosition#toString()} ne montre pas les coordonnées, et
 * aucun appelant ne les journalise.
 */
public interface PositionQueries {

    /**
     * Pour chacun des véhicules donnés, sa dernière position en service si elle est à au plus {@code radiusMeters}
     * mètres de {@code center} (distance à vol d'oiseau sur le géoïde, PostGIS {@code ST_DWithin} sur
     * {@code geography}). Un véhicule sans position en service, ou dont la dernière position est plus loin, est absent
     * du résultat. L'ordre n'est pas défini. Lu dans la transaction de l'appelant s'il y en a une.
     *
     * <p>L'âge de la position n'est pas filtré : c'est la dernière connue, quelle que soit son ancienneté
     * ({@link VehiclePosition#recordedAt()} permet à l'appelant d'en juger).
     *
     * @param radiusMeters rayon en mètres, au moins 1
     */
    List<VehiclePosition> findOnDutyWithin(Collection<UUID> vehicleIds, GeoPoint center, int radiusMeters);

    /**
     * Dernière position en service d'un véhicule.
     *
     * @param recordedAt heure de la mesure sur l'appareil (UTC)
     */
    record VehiclePosition(UUID vehicleId, GeoPoint point, Instant recordedAt) {

        public VehiclePosition {
            Objects.requireNonNull(vehicleId, "vehicleId");
            Objects.requireNonNull(point, "point");
            Objects.requireNonNull(recordedAt, "recordedAt");
        }

        /** Ni coordonnée dans un journal. */
        @Override
        public String toString() {
            return "VehiclePosition[vehicleId=" + vehicleId + ", recordedAt=" + recordedAt + ", coordonnées masquées]";
        }
    }
}
