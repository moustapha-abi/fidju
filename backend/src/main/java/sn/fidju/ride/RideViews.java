package sn.fidju.ride;

import java.time.Instant;
import java.util.UUID;
import sn.fidju.fleet.Vehicle;
import sn.fidju.shared.GeoPoint;

/**
 * Corps de réponse des routes du module, à la forme des schémas du contrat. Ils portent des positions : aucun
 * {@code toString()} ne montre de coordonnée ni de libellé.
 */
final class RideViews {

    private RideViews() {}

    /** Schéma {@code Point}. */
    record PointView(double lat, double lng) {

        static PointView of(GeoPoint point) {
            return new PointView(point.lat(), point.lng());
        }

        @Override
        public String toString() {
            return "Point[coordonnées masquées]";
        }
    }

    /** Schéma {@code Place}. */
    record PlaceView(PointView point, String label, UUID landmarkId) {

        static PlaceView of(GeoPoint point) {
            return new PlaceView(PointView.of(point), null, null);
        }

        static PlaceView of(Place place) {
            return place == null ? null : new PlaceView(PointView.of(place.point()), place.label(), place.landmarkId());
        }

        @Override
        public String toString() {
            return "Place[coordonnées et libellé masqués]";
        }
    }

    /** Schéma {@code VehicleSummary}. */
    record VehicleSummary(UUID id, String plateNumber, String fleetNumber) {

        static VehicleSummary of(Vehicle vehicle) {
            return new VehicleSummary(vehicle.id(), vehicle.plateNumber(), vehicle.fleetNumber());
        }
    }

    /**
     * Schéma {@code Ride}. Champs encore sans source, toujours {@code null} dans cette partie :
     *
     * <ul>
     *   <li>{@code passenger}, {@code customerLanguage} : une course hélée n'a ni compte passager ni client saisi ;
     *   <li>{@code driver} : {@code DriverSummary} exige le prénom du chauffeur, que le cœur ne connaît pas encore
     *       (annuaire des utilisateurs du module {@code account}) ; le chauffeur se retrouve par {@code shiftId} ;
     *   <li>{@code priceEstimateId}, {@code promoCode} : pas d'estimation ni de code sur une course hélée ;
     *   <li>{@code finalPriceXof}, {@code paymentStatus}, {@code mobilePaymentDeadlineAt} : aucun paiement avant
     *       {@code TERMINEE} (ADR 0009) ;
     *   <li>{@code pickupEtaSeconds}, {@code cancellation} et les horodatages des autres étapes : sans objet pour une
     *       course née {@code EN_COURSE}.
     * </ul>
     *
     * <p>Vue unique pour tous les rôles autorisés : les seuls champs que le contrat masque selon le rôle (numéro du
     * passager, numéro de contact et nom du chauffeur) sont absents de cette partie.
     */
    record RideView(
            UUID id,
            RideOrigin origin,
            RideStatus status,
            long version,
            long revision,
            Object passenger,
            String customerLanguage,
            Object driver,
            VehicleSummary vehicle,
            UUID shiftId,
            PlaceView pickup,
            PlaceView dropoff,
            UUID priceEstimateId,
            long announcedPriceXof,
            String promoCode,
            long discountXof,
            long amountDueXof,
            Long finalPriceXof,
            PaymentMethod paymentMethod,
            String paymentStatus,
            Instant mobilePaymentDeadlineAt,
            Integer pickupEtaSeconds,
            Object cancellation,
            Instant createdAt,
            Instant acceptedAt,
            Instant arrivedAt,
            Instant startedAt,
            Instant completedAt,
            Instant paidAt,
            Instant cancelledAt) {

        static RideView of(StoredRide ride, VehicleSummary vehicle) {
            return new RideView(
                    ride.id(),
                    ride.origin(),
                    ride.status(),
                    ride.version(),
                    ride.revision(),
                    null,
                    null,
                    null,
                    vehicle,
                    ride.shiftId(),
                    PlaceView.of(ride.pickup()),
                    PlaceView.of(ride.dropoff()),
                    null,
                    ride.announcedPriceXof(),
                    null,
                    ride.discountXof(),
                    ride.amountDueXof(),
                    null,
                    ride.paymentMethod(),
                    null,
                    null,
                    null,
                    null,
                    ride.createdAt(),
                    null,
                    null,
                    ride.startedAt(),
                    null,
                    null,
                    null);
        }

        @Override
        public String toString() {
            return "Ride[id=" + id + ", origin=" + origin + ", status=" + status + ", version=" + version
                    + ", revision=" + revision + ", positions masquées]";
        }
    }
}
