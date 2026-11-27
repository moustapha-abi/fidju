package sn.fidju.ride;

import java.util.Set;
import sn.fidju.tracking.VehiclePositionUpdate;

/**
 * Règles de {@code DRIVER_POSITION} ({@code docs/api/websocket.md}, section 3.5), sans accès à la base ni au réseau.
 *
 * <ul>
 *   <li>Publié seulement pendant {@code ACCEPTEE}, {@code SUR_PLACE} et {@code EN_COURSE} : jamais avant l'acceptation,
 *       ni après la fin ({@link #publishes}).
 *   <li>Publié seulement pour la position du véhicule attribué, sous le service auquel la course est rattachée
 *       ({@link #concerns}), mesurée à partir de l'acceptation : un point mesuré avant l'attribution, renvoyé tard par
 *       la tablette, n'est pas publié.
 *   <li>{@code pickupEtaSeconds} seulement de {@code ACCEPTEE} à {@code SUR_PLACE} ({@link #carriesPickupEta}).
 * </ul>
 */
final class DriverPositionRules {

    private static final Set<RideStatus> PUBLISHING = Set.of(RideStatus.ACCEPTEE, RideStatus.SUR_PLACE, RideStatus.EN_COURSE);

    private static final Set<RideStatus> WITH_PICKUP_ETA = Set.of(RideStatus.ACCEPTEE, RideStatus.SUR_PLACE);

    private DriverPositionRules() {}

    /** Vrai si une course dans ce statut reçoit la position de son chauffeur. */
    static boolean publishes(RideStatus status) {
        return PUBLISHING.contains(status);
    }

    /** Vrai si le temps d'arrivée estimé au départ est renseigné dans ce statut. */
    static boolean carriesPickupEta(RideStatus status) {
        return WITH_PICKUP_ETA.contains(status);
    }

    /**
     * Vrai si {@code update} est une position à publier pour {@code ride} : course dans un statut qui publie, rattachée
     * au véhicule et au service du lot, et point mesuré à partir de l'acceptation.
     */
    static boolean concerns(StoredRide ride, VehiclePositionUpdate update) {
        return publishes(ride.status())
                && update.vehicleId().equals(ride.vehicleId())
                && update.shiftId().equals(ride.shiftId())
                && ride.acceptedAt() != null
                && !update.recordedAt().isBefore(ride.acceptedAt());
    }
}
