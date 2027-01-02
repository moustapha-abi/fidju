package sn.fidju.tracking;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import sn.fidju.shared.GeoPoint;

/**
 * Lecture des positions en service par les autres modules ({@code docs/conception/evenements-modules.md}, section 3.4 :
 * {@code PositionQueries}). Pour l'instant, les véhicules dont la dernière position en service <strong>du service
 * ouvert</strong> est dans un rayon autour d'un point, que le module {@code dispatch} lit pour chercher les chauffeurs
 * candidats à une course (dossier de conception, section 6, étape 1 : « le cœur cherche en base (PostGIS) »).
 *
 * <p>Seules les positions <strong>en service</strong> en sortent : une position hors service n'est jamais rendue
 * (ADR 0011). Et seule compte la position rattachée au service ouvert donné, jamais celle d'un service précédent du
 * même véhicule, qui peut être d'un autre chauffeur (ADR 0047, décision 2). Ce sont des positions de salariés :
 * {@link VehiclePosition#toString()} ne montre pas les coordonnées, et aucun appelant ne les journalise.
 */
public interface PositionQueries {

    /**
     * Pour chacun des services ouverts donnés, sa dernière position en service (rattachée à ce service, mesurée pas
     * avant son ouverture) si elle est à au plus {@code radiusMeters} mètres de {@code center} (distance sur le
     * géoïde, PostGIS {@code ST_DWithin} sur {@code geography}). Un service sans position, ou dont la dernière position
     * est plus loin, est absent du résultat ; une position en service d'un service précédent du même véhicule n'est
     * jamais retenue. L'ordre n'est pas défini. Lu dans la transaction de l'appelant s'il y en a une.
     *
     * <p><strong>Ancienneté</strong> (décision du product owner titulaire du 21 novembre 2026, option B) : quand le
     * délai « tablette silencieuse » est fixé ({@code silentTabletThresholdSeconds} des paramètres de suivi), un service dont
     * la dernière position en service a été <strong>reçue</strong> par le serveur il y a plus que ce délai est absent du
     * résultat. Même seuil, même horloge et même borne que l'alerte « tablette silencieuse » (ADR 0015, point 6), mais
     * pas la même référence : l'alerte prend le maximum des heures de réception du service, le filtre prend l'heure de
     * réception de la dernière position <em>mesurée</em>. Le filtre n'est donc jamais plus permissif que l'alerte, et il
     * est plus strict quand la dernière position mesurée est arrivée avant une position plus ancienne. Sans délai
     * fixé, aucun filtre d'ancienneté : c'est la dernière connue, quelle que soit son ancienneté.
     *
     * @param radiusMeters rayon en mètres, au moins 1
     */
    List<VehiclePosition> findOnDutyWithin(Collection<ShiftOnVehicle> shifts, GeoPoint center, int radiusMeters);

    /**
     * Dernière position en service rattachée à ce service (mesurée pas avant son ouverture), quelle que soit son
     * ancienneté : c'est à l'appelant de montrer l'heure du relevé. Jamais la position d'un autre service du véhicule, ni
     * une position hors service. Lue pour le suivi public d'une course partagée ({@code getSharedRide}, L1-RID-04).
     *
     * @return vide si aucune position de ce service n'a été reçue
     */
    Optional<VehiclePosition> findLatestOfShift(ShiftOnVehicle shift);

    /**
     * Service ouvert d'un véhicule, tel que le module {@code driver} le donne à lire.
     *
     * @param startedAt heure d'ouverture du service (heure de réception par le serveur) : borne basse des positions
     */
    record ShiftOnVehicle(UUID vehicleId, UUID shiftId, Instant startedAt) {

        public ShiftOnVehicle {
            Objects.requireNonNull(vehicleId, "vehicleId");
            Objects.requireNonNull(shiftId, "shiftId");
            Objects.requireNonNull(startedAt, "startedAt");
        }
    }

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
