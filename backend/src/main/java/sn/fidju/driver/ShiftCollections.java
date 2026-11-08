package sn.fidju.driver;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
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
 * <p>Donne aussi le total des paiements mobiles réussis du service ({@link #mobileMoneyOf}, champ
 * {@code mobileMoneyCollectedXof} du récapitulatif), nul tant que le paiement Wave (L1-PAY-02) n'écrit aucun paiement
 * mobile.
 */
public interface ShiftCollections {

    /**
     * Total des paiements mobiles réussis des courses du service (moyen autre que {@code CASH}, statut
     * {@code SUCCEEDED}), en francs CFA entiers : information du récapitulatif, rien à remettre. Lu dans la transaction de
     * l'appelant.
     *
     * @return 0 si aucune course du service n'a de paiement mobile réussi
     */
    long mobileMoneyOf(UUID shiftId);

    /**
     * Encaissements en espèces réussis des courses du service. Lu dans la transaction de l'appelant : à la fermeture du
     * service ({@code closeShift}), sous le verrou du service.
     *
     * @return compteur et sommes, à zéro si aucune course du service n'a été payée en espèces
     */
    CashCollection cashOf(UUID shiftId);

    /**
     * Encaissements en espèces réussis des courses du service, un par course, par heure d'encaissement croissante puis
     * par identifiant de paiement (ordre de la base) : ceux que compte {@link #cashOf}, détaillés pour
     * {@code listCashHandoverPayments} (L1-DRV-02, partie 4a). Lu dans la transaction de l'appelant.
     *
     * @param after position du dernier encaissement de la page précédente, {@code null} pour la première page
     * @param limit nombre maximal d'encaissements rendus, d'au moins 1
     */
    List<CashPaymentLine> cashPaymentsOf(UUID shiftId, CashPaymentPosition after, int limit);

    /**
     * Position d'un encaissement dans {@link #cashPaymentsOf} : heure d'encaissement, puis identifiant du paiement.
     */
    record CashPaymentPosition(Instant collectedAt, UUID paymentId) {

        public CashPaymentPosition {
            Objects.requireNonNull(collectedAt, "collectedAt");
            Objects.requireNonNull(paymentId, "paymentId");
        }
    }

    /**
     * Encaissement en espèces réussi d'une course du service (schéma {@code CashHandoverPayment} du contrat). Le motif
     * d'écart est un texte libre saisi par le chauffeur : {@link #toString()} ne le montre pas, et il n'est jamais
     * journalisé.
     *
     * @param paymentId paiement en espèces réussi
     * @param rideId course payée
     * @param collectedAt heure d'enregistrement de l'encaissement par le serveur ({@code Payment.completedAt}), UTC
     * @param amountDueXof montant dû de la course (prix annoncé moins la réduction), en francs CFA entiers
     * @param amountXof montant déclaré par le chauffeur, en francs CFA entiers
     * @param discrepancyReason motif d'écart tel que saisi, {@code null} si aucun
     */
    record CashPaymentLine(
            UUID paymentId,
            UUID rideId,
            Instant collectedAt,
            long amountDueXof,
            long amountXof,
            String discrepancyReason) {

        public CashPaymentLine {
            Objects.requireNonNull(paymentId, "paymentId");
            Objects.requireNonNull(rideId, "rideId");
            Objects.requireNonNull(collectedAt, "collectedAt");
            if (amountDueXof < 0 || amountXof < 0) {
                throw new IllegalArgumentException("Montants négatifs.");
            }
        }

        /** Écart {@code amountXof - amountDueXof} : négatif si le chauffeur a déclaré moins que le montant dû. */
        public long discrepancyXof() {
            return Math.subtractExact(amountXof, amountDueXof);
        }

        /** Position de l'encaissement, pour reprendre la liste après lui. */
        public CashPaymentPosition position() {
            return new CashPaymentPosition(collectedAt, paymentId);
        }

        @Override
        public String toString() {
            return "CashPaymentLine[paymentId=" + paymentId + ", rideId=" + rideId + ", motif masqué]";
        }
    }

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
