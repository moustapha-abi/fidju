package sn.fidju.pricing;

import java.time.Instant;
import java.util.UUID;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Ligne de la table {@code price_estimates} (migration V8) : une estimation, écrite une fois et jamais modifiée.
 *
 * @param customerPhone numéro du client qui appelle, saisi par l'opérateur ; {@code null} sinon. Donnée personnelle :
 *     {@link PhoneNumber#toString()} est masqué
 * @param promo code promotionnel appliqué, ou {@code null} sans code
 */
record StoredEstimate(
        UUID id,
        UUID fareId,
        long priceXof,
        long discountXof,
        long amountDueXof,
        GeoPoint pickup,
        GeoPoint dropoff,
        UUID createdByUserId,
        EstimateRequesterRole createdByRole,
        PhoneNumber customerPhone,
        Instant createdAt,
        Instant expiresAt,
        Promo promo) {

    /** Code appliqué : son identifiant et sa forme enregistrée. */
    record Promo(UUID id, String code) {

        @Override
        public String toString() {
            return "Promo[id=" + id + "]";
        }
    }

    /** Les coordonnées et le numéro ne sont jamais écrits dans un journal. */
    @Override
    public String toString() {
        return "StoredEstimate[id=" + id + ", fareId=" + fareId + ", role=" + createdByRole + "]";
    }
}
