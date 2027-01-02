package sn.fidju.ride;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import sn.fidju.ride.RideViews.PointView;
import sn.fidju.ride.RideViews.VehicleSummary;

/**
 * Vue publique d'une course partagée (schéma {@code SharedRideView}) : ces champs et aucun autre. Le contrat interdit
 * d'en ajouter sans nouvelle version.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
record SharedRideView(
        RideStatus status,
        String driverFirstName,
        VehicleSummary vehicle,
        PointView lastPosition,
        Instant lastPositionAt,
        Instant updatedAt) {

    /** Vue sans chauffeur, véhicule ni position : course sans chauffeur ou finie. */
    static SharedRideView statusOnly(RideStatus status, Instant updatedAt) {
        return new SharedRideView(status, null, null, null, null, updatedAt);
    }

    /** Ni prénom, ni plaque, ni position dans un journal. */
    @Override
    public String toString() {
        return "SharedRideView[status=" + status + ", updatedAt=" + updatedAt + "]";
    }
}
