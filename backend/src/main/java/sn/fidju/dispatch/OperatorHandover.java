package sn.fidju.dispatch;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Écouteur des transitions de course du module Attribution (L1-DSP-02, partie 1, étendu par L1-DSP-01, partie 4a).
 *
 * <ul>
 *   <li>Une course qui entre en {@code RECHERCHE} lance l'attribution automatique ({@link DispatchAttribution#start}) :
 *       première proposition au chauffeur le plus proche, ou, <strong>tant que les paramètres d'attribution n'ont jamais
 *       été saisis</strong>, bascule aussitôt en {@code DISPATCH_OPERATEUR} ({@code RideAssignment#handOverToOperator},
 *       auteur {@code SYSTEM}), pour qu'aucune course ne soit invisible de l'opérateur (ADR 0039, point 2, étendu par
 *       l'ADR 0063, décision 5). La règle « faute de candidat » du dossier de conception, section 6, remplace la bascule
 *       immédiate de l'ADR 0039 dès que les paramètres sont saisis.
 *   <li>Une course qui quitte la {@code RECHERCHE} (annulée, attribuée à la main, basculée chez l'opérateur) voit sa
 *       proposition en attente retirée ({@link DispatchAttribution#withdraw}).
 * </ul>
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
 * <p>Idempotent (règle 7) : un événement livré deux fois ne fait ni deux propositions (une course qui en a déjà reçu
 * une n'en reçoit pas de seconde), ni deux bascules (la bascule n'agit que sur une course encore en {@code RECHERCHE},
 * verrouillée). Le nom de la méthode et de la classe forment l'identifiant de l'écouteur au registre : les renommer
 * laisserait sans écouteur les livraisons en attente.
 *
 * <p>La note des chauffeurs n'entre pas dans la décision (ADR 0033). Journaux : identifiants seulement.
 */
@Component
class OperatorHandover {

    private final DispatchAttribution attribution;

    OperatorHandover(DispatchAttribution attribution) {
        this.attribution = attribution;
    }

    /** Vrai si l'événement fait entrer une course en recherche d'un chauffeur. */
    static boolean startsSearch(RideStatusChanged event) {
        return event.toStatus() == RideStatus.RECHERCHE;
    }

    /** Vrai si l'événement fait sortir une course de la recherche d'un chauffeur. */
    static boolean leavesSearch(RideStatusChanged event) {
        return event.fromStatus() == RideStatus.RECHERCHE && event.toStatus() != RideStatus.RECHERCHE;
    }

    @ApplicationModuleListener
    public void on(RideStatusChanged event) {
        if (startsSearch(event)) {
            attribution.start(event.rideId());
        } else if (leavesSearch(event)) {
            attribution.withdraw(event.rideId());
        }
    }
}
