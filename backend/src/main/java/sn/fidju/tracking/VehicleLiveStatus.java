package sn.fidju.tracking;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.shared.GeoPoint;

/**
 * Schéma {@code VehicleLiveStatus} du contrat : état d'un véhicule dans la vue « Flotte en direct » du back-office
 * ({@code listLatestVehiclePositions}, {@code getLatestVehiclePosition}).
 *
 * <p>Données personnelles et positions : {@link #toString()} ne montre ni le nom du chauffeur ni une coordonnée.
 *
 * @param driver chauffeur du service ouvert, {@code null} hors service ou s'il est inconnu de l'annuaire des comptes
 * @param shiftId service ouvert du véhicule, {@code null} hors service
 * @param currentRideId course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} du chauffeur, {@code null} sinon
 * @param lastPosition dernière position <strong>en service</strong> (ADR 0011), {@code null} si le véhicule n'en a pas
 * @param receivedAt heure de réception de cette position par le serveur, {@code null} avec elle
 * @param silent alerte « tablette silencieuse » ouverte ; toujours {@code false} tant que L1-TRK-02 n'est pas réalisée
 */
record VehicleLiveStatus(
        VehicleView vehicle,
        DriverView driver,
        UUID shiftId,
        LiveAvailability availability,
        UUID currentRideId,
        PositionView lastPosition,
        Instant receivedAt,
        boolean silent) {

    VehicleLiveStatus {
        Objects.requireNonNull(vehicle, "vehicle");
        Objects.requireNonNull(availability, "availability");
    }

    @Override
    public String toString() {
        return "VehicleLiveStatus[vehicleId=" + vehicle.id() + ", shiftId=" + shiftId + ", availability="
                + availability + ", currentRideId=" + currentRideId + ", receivedAt=" + receivedAt + ", silent="
                + silent + ", chauffeur et coordonnées masqués]";
    }

    /** Schéma {@code DriverAvailability} du contrat. */
    enum LiveAvailability {
        /** Hors service : aucun service ouvert sur le véhicule. */
        OFF_DUTY,
        /** En service, sans course. */
        AVAILABLE,
        /** En service, course attribuée ou en cours. */
        ON_RIDE
    }

    /** Schéma {@code VehicleSummary} du contrat. */
    record VehicleView(UUID id, String plateNumber, String fleetNumber) {}

    /**
     * Schéma {@code DriverSummary} du contrat, dans sa vue du back-office : identifiant, prénom et nom seulement. Ni la
     * note du chauffeur ({@code averageRating}, réservée à la vue du passager d'une course, ADR 0033 ; L1-RID-04), ni le
     * numéro à appeler ({@code contactPhoneNumber}, réservé au passager de {@code ACCEPTEE} à {@code TERMINEE}) : ces
     * champs, facultatifs, sont absents de la réponse.
     */
    record DriverView(UUID id, String firstName, String lastName) {

        @Override
        public String toString() {
            return "DriverSummary[id=" + id + ", nom masqué]";
        }
    }

    /** Schéma {@code PositionPoint} du contrat ; {@link GeoPoint#toString()} masque les coordonnées. */
    record PositionView(
            Instant recordedAt,
            GeoPoint point,
            PositionSource source,
            Double speedMetersPerSecond,
            Double headingDegrees,
            Double accuracyMeters) {

        @Override
        public String toString() {
            return "PositionPoint[recordedAt=" + recordedAt + ", source=" + source + ", coordonnées masquées]";
        }
    }

    /** Schéma {@code VehicleLiveStatusPage} du contrat. */
    record Page(List<VehicleLiveStatus> items, String nextCursor) {

        Page {
            items = List.copyOf(items);
        }
    }
}
