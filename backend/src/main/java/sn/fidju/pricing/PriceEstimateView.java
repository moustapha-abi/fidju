package sn.fidju.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;
import sn.fidju.shared.GeoPoint;

/**
 * Schéma {@code PriceEstimate} du contrat. Montants en {@code long} : jamais de type flottant pour l'argent. Distance,
 * durée et tracé du trajet (OSRM) ne sont pas encore calculés : toujours {@code null}, ce que le contrat admet (« leur
 * absence ne bloque pas l'estimation »).
 *
 * @param promoCode code promotionnel appliqué, en majuscules ; {@code null} sans code
 */
record PriceEstimateView(
        UUID id,
        long priceXof,
        String currency,
        UUID fareId,
        String promoCode,
        long discountXof,
        long amountDueXof,
        Point pickup,
        Point dropoff,
        Integer distanceMeters,
        Integer durationSeconds,
        JsonNode route,
        Instant expiresAt) {

    static PriceEstimateView of(StoredEstimate estimate) {
        return new PriceEstimateView(
                estimate.id(),
                estimate.priceXof(),
                FareEntity.CURRENCY,
                estimate.fareId(),
                estimate.promo() == null ? null : estimate.promo().code(),
                estimate.discountXof(),
                estimate.amountDueXof(),
                Point.of(estimate.pickup()),
                Point.of(estimate.dropoff()),
                null,
                null,
                null,
                estimate.expiresAt());
    }

    /** Schéma {@code Point} du contrat. */
    record Point(double lat, double lng) {

        static Point of(GeoPoint point) {
            return new Point(point.lat(), point.lng());
        }

        /** Coordonnées masquées : un point n'entre jamais dans un journal. */
        @Override
        public String toString() {
            return "Point[coordonnées masquées]";
        }
    }
}
