package sn.fidju.pricing;

/**
 * Résultat de l'enregistrement de l'usage d'un code à la création d'une course ({@link PromoCodeRedemptions#redeem}).
 * Seuls {@link NoCode} et {@link Redeemed} permettent de créer la course ; les deux refus portent le nom d'un code
 * {@code ErrorCode} du contrat ({@code PROMO_CODE_EXHAUSTED}, {@code PROMO_CODE_PASSENGER_LIMIT_REACHED}).
 */
public sealed interface PromoCodeRedemption {

    /** L'estimation ne porte pas de code : rien à enregistrer. */
    record NoCode() implements PromoCodeRedemption {}

    /** Usage enregistré : code appliqué et réduction figée de l'estimation, en XOF. */
    record Redeemed(String code, long discountXof) implements PromoCodeRedemption {

        @Override
        public String toString() {
            return "Redeemed[discountXof=" + discountXof + "]";
        }
    }

    /** Le dernier usage a été pris depuis l'estimation : rien n'est écrit. */
    record Exhausted() implements PromoCodeRedemption {}

    /** Le passager a atteint sa limite depuis l'estimation : rien n'est écrit. */
    record PassengerLimitReached() implements PromoCodeRedemption {}
}
