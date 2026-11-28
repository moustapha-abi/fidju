package sn.fidju.dispatch;

import java.time.Instant;
import java.util.UUID;
import sn.fidju.ride.RideQueries.OfferedPlace;
import sn.fidju.ride.RideQueries.OfferedRide;

/**
 * Schéma {@code DispatchOffer} du contrat : la proposition de course telle que le chauffeur la voit (route
 * {@code getCurrentDispatchOffer}, réponse de {@code declineDispatchOffer}). Ni le nom ni le numéro du client n'y
 * figurent.
 *
 * <p>Porte des positions : aucun {@code toString()} ne montre de coordonnée ni de libellé.
 *
 * @param status statut de la proposition ({@code PENDING}, {@code ACCEPTED}, {@code DECLINED}, {@code EXPIRED} ou
 *     {@code WITHDRAWN}), nom du statut du contrat
 * @param dropoff arrivée, {@code null} tant qu'elle n'est pas saisie
 * @param paymentMethod mode de paiement prévu ({@code PaymentMethod} du contrat)
 */
record DispatchOfferView(
        UUID id,
        UUID rideId,
        OfferStatus status,
        int attempt,
        PlaceView pickup,
        PlaceView dropoff,
        Long announcedPriceXof,
        Long amountDueXof,
        String paymentMethod,
        Integer pickupEtaSeconds,
        Integer pickupDistanceMeters,
        Instant offeredAt,
        Instant expiresAt) {

    /** Schéma {@code Point}. */
    record PointView(double lat, double lng) {

        @Override
        public String toString() {
            return "Point[coordonnées masquées]";
        }
    }

    /** Schéma {@code Place}. */
    record PlaceView(PointView point, String label, UUID landmarkId) {

        static PlaceView of(OfferedPlace place) {
            return place == null
                    ? null
                    : new PlaceView(
                            new PointView(place.point().lat(), place.point().lng()), place.label(), place.landmarkId());
        }

        @Override
        public String toString() {
            return "Place[coordonnées et libellé masqués]";
        }
    }

    static DispatchOfferView of(DispatchOffers.StoredOffer offer, OfferedRide ride) {
        return new DispatchOfferView(
                offer.id(),
                offer.rideId(),
                offer.status(),
                offer.attempt(),
                PlaceView.of(ride.pickup()),
                PlaceView.of(ride.dropoff()),
                ride.announcedPriceXof(),
                ride.amountDueXof(),
                ride.paymentMethod(),
                offer.pickupEtaSeconds(),
                offer.pickupDistanceMeters(),
                offer.offeredAt(),
                offer.expiresAt());
    }

    @Override
    public String toString() {
        return "DispatchOffer[id=" + id + ", rideId=" + rideId + ", status=" + status + ", attempt=" + attempt
                + ", lieux masqués]";
    }
}
