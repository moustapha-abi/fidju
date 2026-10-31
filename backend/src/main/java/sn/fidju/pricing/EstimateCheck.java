package sn.fidju.pricing;

import java.util.Objects;
import java.util.UUID;
import sn.fidju.shared.GeoPoint;

/**
 * Résultat du contrôle d'une estimation du prix à la création d'une course ({@link PriceEstimates#check}). Le module
 * {@code ride} traduit chaque cas en réponse de son opération : {@link Valid} donne le prix annoncé, la réduction et le
 * montant dû à figer sur la course ; {@link Expired} correspond à {@code 422 ESTIMATE_EXPIRED} du contrat.
 */
public sealed interface EstimateCheck {

    /**
     * Estimation valide : non expirée, tarif inchangé depuis, même numéro de client.
     *
     * @param estimateId identifiant de l'estimation
     * @param fareId version du tarif appliquée, toujours en vigueur
     * @param priceXof prix annoncé, en francs CFA entiers
     * @param discountXof réduction d'un code promotionnel ; 0 sans code
     * @param amountDueXof montant dû, {@code priceXof - discountXof}
     * @param pickup départ estimé ({@code toString()} masqué)
     * @param dropoff arrivée estimée ({@code toString()} masqué)
     */
    record Valid(
            UUID estimateId,
            UUID fareId,
            long priceXof,
            long discountXof,
            long amountDueXof,
            GeoPoint pickup,
            GeoPoint dropoff)
            implements EstimateCheck {

        public Valid {
            Objects.requireNonNull(estimateId, "estimateId");
            Objects.requireNonNull(fareId, "fareId");
            Objects.requireNonNull(pickup, "pickup");
            Objects.requireNonNull(dropoff, "dropoff");
            if (priceXof < 1 || discountXof < 0 || discountXof > priceXof || amountDueXof != priceXof - discountXof) {
                throw new IllegalArgumentException("Montants d'estimation incohérents.");
            }
        }
    }

    /** Estimation inconnue, ou demandée par un autre compte : à traiter comme une ressource inconnue. */
    record Unknown() implements EstimateCheck {}

    /**
     * Estimation caduque : fin de validité atteinte, ou tarif modifié depuis l'estimation ({@code 422 ESTIMATE_EXPIRED}
     * du contrat).
     */
    record Expired() implements EstimateCheck {}

    /**
     * Estimation demandée par l'opérateur pour un autre numéro de client que celui de la course (le contrat de
     * {@code createOperatorRide} exige le même {@code customerPhone}). Le code d'erreur reste à fixer par le module
     * {@code ride}.
     */
    record CustomerPhoneMismatch() implements EstimateCheck {}
}
