package sn.fidju.dispatch;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.ride.RideAssignment;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Bascule en dispatch opérateur (L1-DSP-02, partie 1) : toute course qui passe en {@code RECHERCHE} passe aussitôt en
 * {@code DISPATCH_OPERATEUR} ({@link RideAssignment#handOverToOperator}) et entre dans la file des demandes sans
 * chauffeur, même si un chauffeur est disponible.
 *
 * <p>Décision du product owner du 1er novembre 2026 : tant que l'attribution automatique (L1-DSP-01 : classement par
 * temps d'arrivée, rayon, propositions successives) n'existe pas, personne d'autre que l'opérateur ne peut attribuer la
 * course ; la laisser en {@code RECHERCHE} la laisserait hors de toute file. La règle « faute de candidat » (bascule
 * seulement quand aucun chauffeur n'est disponible, {@code sn.fidju.driver.DriverAvailability}) reviendra avec
 * L1-DSP-01, qui n'aura qu'à remplacer {@link #handsOverAtOnce}. {@code DriverAvailability} reste utilisé par
 * l'attribution manuelle.
 *
 * <p>Écoute {@link RideStatusChanged} en {@code @ApplicationModuleListener}
 * ({@code docs/conception/evenements-modules.md}, section 1, règle 5, et section 3.7) : après validation de la
 * transaction qui l'a publié, de façon asynchrone, dans une nouvelle transaction. Chaque livraison est enregistrée dans
 * le registre de publications de Spring Modulith ({@code fidju.event_publication}, migration V16) dans la transaction
 * de l'émetteur, et supprimée une fois l'écouteur terminé. Si le processus s'arrête avant, ou si l'écouteur échoue (sa
 * transaction est annulée, la course reste en {@code RECHERCHE}), la livraison reste au registre : elle est rejouée au
 * redémarrage et par la reprise périodique pendant une heure, et signalée par une alerte d'exploitation au bout de
 * cinq minutes ({@code sn.fidju.shared.EventPublicationResubmission}).
 *
 * <p>Idempotent (règle 7) : un événement livré deux fois (rejeu, reprise d'une livraison encore en cours) ne fait
 * qu'une transition, la bascule n'agissant que sur une course encore en {@code RECHERCHE}, verrouillée ; elle est
 * journalisée avec l'auteur {@code SYSTEM}. Le nom de la méthode et de la classe forment l'identifiant de l'écouteur au
 * registre : les renommer laisserait sans écouteur les livraisons en attente.
 *
 * <p>La note des chauffeurs n'entre pas dans la décision (ADR 0033). Journaux : identifiants seulement.
 */
@Component
class OperatorHandover {

    private final RideAssignment rides;

    OperatorHandover(RideAssignment rides) {
        this.rides = rides;
    }

    /** Vrai si l'événement fait entrer une course en recherche d'un chauffeur. */
    static boolean startsSearch(RideStatusChanged event) {
        return event.toStatus() == RideStatus.RECHERCHE;
    }

    /**
     * Décision de bascule pour une course qui entre en {@code RECHERCHE} : toujours vrai tant que l'attribution
     * automatique (L1-DSP-01) n'existe pas (décision du product owner du 1er novembre 2026). L1-DSP-01 remplacera
     * cette décision par la règle « faute de candidat ».
     */
    static boolean handsOverAtOnce(RideStatusChanged event) {
        return startsSearch(event);
    }

    @ApplicationModuleListener
    public void on(RideStatusChanged event) {
        if (handsOverAtOnce(event)) {
            rides.handOverToOperator(event.rideId());
        }
    }
}
