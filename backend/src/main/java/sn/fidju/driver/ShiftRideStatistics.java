package sn.fidju.driver;

import java.util.UUID;

/**
 * Interface fournisseur (SPI) : courses d'un service ({@code docs/conception/evenements-modules.md}, sections 1 et 3.3),
 * pour les compteurs du récapitulatif de service ({@code ShiftSummary} : {@code rideCount}, {@code ridesByOrigin},
 * {@code cancelledRideCount}, {@code unpaidRideCount}).
 *
 * <p>Implémentée par le module {@code ride}, qui tient les courses : le module Chauffeurs ne peut pas l'appeler
 * directement sans cycle ({@code evenements-modules.md}, section 1, règle 3). Une course est « du service » quand elle
 * porte son identifiant ({@code Ride.shiftId}), posé à l'attribution (ou à la création d'une course hélée) et conservé
 * ensuite, annulation comprise.
 */
public interface ShiftRideStatistics {

    /**
     * Compteurs des courses du service. Lu dans la transaction de l'appelant.
     *
     * @return compteurs, à zéro si aucune course ne porte ce service
     */
    ShiftRideCounts countsOf(UUID shiftId);

    /**
     * Compteurs des courses d'un service.
     *
     * @param appRideCount courses {@code TERMINEE} ou {@code PAYEE} d'origine {@code APP}
     * @param operatorRideCount courses {@code TERMINEE} ou {@code PAYEE} d'origine {@code OPERATEUR}
     * @param hailedRideCount courses {@code TERMINEE} ou {@code PAYEE} d'origine {@code HELEE}
     * @param cancelledRideCount courses {@code ANNULEE} qui portent le service
     * @param unpaidRideCount courses {@code TERMINEE} sans paiement réussi (celles de « Courses non payées »)
     */
    record ShiftRideCounts(
            int appRideCount, int operatorRideCount, int hailedRideCount, int cancelledRideCount, int unpaidRideCount) {

        /** Aucune course. */
        public static final ShiftRideCounts NONE = new ShiftRideCounts(0, 0, 0, 0, 0);

        public ShiftRideCounts {
            if (appRideCount < 0
                    || operatorRideCount < 0
                    || hailedRideCount < 0
                    || cancelledRideCount < 0
                    || unpaidRideCount < 0) {
                throw new IllegalArgumentException("Compteurs négatifs.");
            }
        }

        /**
         * Courses terminées ou payées du service ({@code ShiftSummary.rideCount}) : somme des trois origines.
         *
         * @throws ArithmeticException si la somme dépasse un {@code int}
         */
        public int completedRideCount() {
            return Math.addExact(Math.addExact(appRideCount, operatorRideCount), hailedRideCount);
        }
    }
}
