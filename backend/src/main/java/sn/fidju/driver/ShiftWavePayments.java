package sn.fidju.driver;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Interface fournisseur (SPI) : courses d'un service dont le paiement Wave est en attente (ADR 0061, décision 6 ;
 * description du tag {@code payment} du contrat), pour le refus {@code 409 WAVE_PAYMENT_PENDING} de {@code closeShift}
 * (L1-DRV-01, issue #583). Depuis le contrat 3.34.0, une course prévue en espèces avec un paiement Wave en ligne en
 * attente en fait partie.
 *
 * <p>Implémentée par le module {@code payment}, qui tient les paiements et lit les courses par l'API publique du module
 * Courses : le module Chauffeurs ne peut appeler ni l'un ni l'autre sans cycle ({@code evenements-modules.md}, section 1,
 * règle 3).
 */
public interface ShiftWavePayments {

    /**
     * Courses du service dont le paiement Wave est en attente à l'instant donné. Lu dans la transaction de l'appelant,
     * sous le verrou du service ; l'ordre de la liste n'est pas fixé.
     *
     * @param at heure du serveur du contrôle
     * @return les courses en attente, liste vide s'il n'y en a aucune
     */
    List<PendingWaveRide> pendingRidesOf(UUID shiftId, Instant at);

    /**
     * Course en attente d'un paiement Wave (schéma {@code PendingWaveRide} du contrat). Aucune donnée du passager.
     *
     * @param rideId identifiant de la course
     * @param amountDueXof montant dû de la course, en francs CFA entiers
     * @param mobilePaymentDeadlineAt échéance de l'attente, en UTC, pour une course prévue {@code WAVE} (sans échéance,
     *     elle n'est pas en attente : question 58, réponse A du 10 décembre 2026) ; {@code null} pour une course prévue
     *     en espèces avec un paiement Wave en ligne en attente (contrat 3.34.0, question 123, option C)
     */
    record PendingWaveRide(UUID rideId, long amountDueXof, Instant mobilePaymentDeadlineAt) {

        public PendingWaveRide {
            Objects.requireNonNull(rideId, "rideId");
            if (amountDueXof < 0) {
                throw new IllegalArgumentException("Montant dû négatif.");
            }
        }
    }
}
