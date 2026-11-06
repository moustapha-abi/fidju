package sn.fidju.driver;

import java.util.UUID;

/**
 * Interface fournisseur (SPI) : encaissements d'un service ({@code docs/conception/evenements-modules.md}, section 3.3,
 * ADR 0012). Base du montant attendu de la remise de caisse ({@code CashHandover.expectedAmountXof}), de la somme des
 * montants déclarés ({@code declaredAmountXof}) et des espèces à remettre du récapitulatif
 * ({@code ShiftSummary.cashCollectedXof}).
 *
 * <p>Implémentée par le module {@code payment}, qui tient les paiements : le module Chauffeurs ne peut pas l'appeler
 * directement sans cycle ({@code payment} dépend de {@code ride}, qui dépend de {@code driver} ;
 * {@code evenements-modules.md}, section 1, règle 3).
 *
 * <p>Pas encore : total des paiements mobiles réussis du service ({@code mobileMoneyCollectedXof}), qui viendra avec le
 * paiement Wave (L1-PAY-02).
 */
public interface ShiftCollections {

    /**
     * Encaissements en espèces réussis des courses du service. Lu dans la transaction de l'appelant : à la fermeture du
     * service ({@code closeShift}), sous le verrou du service.
     *
     * @return compteur et sommes, à zéro si aucune course du service n'a été payée en espèces
     */
    CashCollection cashOf(UUID shiftId);

    /**
     * Encaissements en espèces d'un service.
     *
     * @param cashRideCount nombre de courses du service payées en espèces (paiement {@code CASH} {@code SUCCEEDED})
     * @param expectedAmountXof somme de leurs montants dus ({@code amountDueXof} : prix annoncé moins la réduction), en
     *     francs CFA entiers
     * @param declaredAmountXof somme des montants déclarés par le chauffeur à chaque encaissement, en francs CFA entiers
     */
    record CashCollection(int cashRideCount, long expectedAmountXof, long declaredAmountXof) {

        /** Aucun encaissement en espèces. */
        public static final CashCollection NONE = new CashCollection(0, 0L, 0L);

        public CashCollection {
            if (cashRideCount < 0 || expectedAmountXof < 0 || declaredAmountXof < 0) {
                throw new IllegalArgumentException("Encaissements négatifs.");
            }
        }
    }
}
