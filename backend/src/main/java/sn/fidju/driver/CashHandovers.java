package sn.fidju.driver;

import java.util.UUID;

/**
 * API publique : remise de caisse d'un service vue d'un encaissement en espèces ({@code docs/conception/
 * evenements-modules.md}, sections 3.3 et 3.8, ADR 0012). Appelée par le module Paiement dans la transaction de
 * {@code recordCashPayment}, en deux temps :
 *
 * <ol>
 *   <li>{@link #admitCashPayment} avant d'écrire le paiement : prend le verrou du service, puis celui de sa remise si
 *       elle existe ; une remise déjà validée refuse l'encaissement ;
 *   <li>{@link #recalculateAfterCashPayment} après l'écriture du paiement et le passage de la course à {@code PAYEE} :
 *       recalcule la remise si elle attend sa validation (service fermé), avec l'encaissement qui vient d'être écrit.
 * </ol>
 *
 * <p>Le verrou du service est celui de la fermeture ({@code closeShift}) : un encaissement et la fermeture du même service
 * passent l'un après l'autre, si bien que la remise créée à la fermeture compte l'encaissement fait avant elle, et que
 * l'encaissement fait après elle la recalcule. Le verrou de la remise est celui de la validation
 * ({@code validateCashHandover}) : une validation et un encaissement du même service passent l'un après l'autre ; la
 * validation porte sur le montant attendu recalculé, ou l'encaissement est refusé.
 *
 * <p>Ordre des verrous dans {@code recordCashPayment} : course (module Courses), puis service, puis remise. La fermeture
 * prend le service seul ; la validation, la remise seule. Aucun cycle.
 */
public interface CashHandovers {

    /**
     * Admission d'un encaissement en espèces d'une course du service, à appeler avant d'écrire le paiement, dans la
     * transaction de l'encaissement. Prend le verrou du service, puis celui de sa remise s'il est fermé ; les deux sont
     * tenus jusqu'à la fin de la transaction.
     *
     * @param shiftId service de la course encaissée
     * @return {@link CashPaymentAdmission#ADMITTED} si le service est ouvert ou si sa remise attend sa validation (et,
     *     par prudence, pour un service fermé sans remise, qui ne peut venir que d'une fermeture antérieure à la
     *     migration V23 : l'encaissement est admis, rien n'est recalculé et un avertissement est journalisé) ;
     *     {@link CashPaymentAdmission#HANDOVER_VALIDATED} si la remise du service est validée : l'encaissement doit être
     *     refusé ({@code 409 CASH_HANDOVER_ALREADY_VALIDATED}) et la course reste non payée (ADR 0012)
     * @throws IllegalStateException si le service est inconnu (la course en porte toujours un connu)
     */
    CashPaymentAdmission admitCashPayment(UUID shiftId);

    /**
     * Recalcul de la remise du service après l'écriture d'un encaissement admis par {@link #admitCashPayment}, dans la même
     * transaction : si le service est fermé et que sa remise attend sa validation, son nombre de courses payées en espèces,
     * son montant attendu et son montant déclaré sont relus par la SPI {@link ShiftCollections}, qui voit l'encaissement
     * qui vient d'être écrit. Service ouvert : rien à faire, la remise sera créée à la fermeture.
     *
     * @throws IllegalStateException si la remise est validée (impossible après une admission, sous les verrous tenus)
     */
    void recalculateAfterCashPayment(UUID shiftId);

    /** Réponse de {@link #admitCashPayment}. */
    enum CashPaymentAdmission {
        /** Encaissement admis : service ouvert, ou remise du service à valider (elle sera recalculée). */
        ADMITTED,
        /** Remise du service déjà validée : encaissement refusé, course laissée non payée. */
        HANDOVER_VALIDATED
    }
}
