package sn.fidju.dispatch;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import sn.fidju.driver.AvailableDriver;
import sn.fidju.driver.DriverAvailability;
import sn.fidju.ride.RideAssignment;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Bascule en dispatch opérateur (L1-DSP-02, partie 1) : à chaque course qui passe en {@code RECHERCHE}, si aucun
 * chauffeur n'est disponible (service ouvert, véhicule {@code ACTIVE}, aucune course active : {@link DriverAvailability}),
 * la course passe en {@code DISPATCH_OPERATEUR} ({@link RideAssignment#handOverToOperator}) et entre dans la file des
 * demandes sans chauffeur. S'il existe au moins un chauffeur disponible, la course reste en {@code RECHERCHE} :
 * classement par temps d'arrivée, rayon et propositions successives relèvent de l'attribution automatique (L1-DSP-01),
 * pas encore réalisée.
 *
 * <p>Écoute {@link RideStatusChanged} en {@code @ApplicationModuleListener}
 * ({@code docs/conception/evenements-modules.md}, section 1, règle 5, et section 3.7) : après validation de la
 * transaction qui l'a publié, de façon asynchrone, dans une nouvelle transaction. Chaque livraison est enregistrée dans le registre de publications de Spring Modulith
 * ({@code fidju.event_publication}, migration V16) dans la transaction de l'émetteur, et supprimée une fois
 * l'écouteur terminé. Si le processus s'arrête avant, ou si l'écouteur échoue (sa transaction est annulée, la course
 * reste en {@code RECHERCHE}), la livraison reste au registre : elle est rejouée au redémarrage et par la reprise
 * périodique ({@code sn.fidju.shared.EventPublicationResubmission}). La course ne reste donc pas en {@code RECHERCHE}
 * hors de la file de l'opérateur.
 *
 * <p>Idempotent (règle 7) : un événement livré deux fois (rejeu, reprise d'une livraison encore en cours) ne fait
 * qu'une transition, la bascule n'agissant que sur une course encore en {@code RECHERCHE}, verrouillée. Le nom de la
 * méthode et de la classe forment l'identifiant de l'écouteur au registre : les renommer laisserait sans écouteur les
 * livraisons en attente.
 *
 * <p>La note des chauffeurs n'entre pas dans la décision (ADR 0033). Journaux : identifiants seulement.
 */
@Component
class OperatorHandover {

    private static final Logger log = LoggerFactory.getLogger(OperatorHandover.class);

    private final DriverAvailability availability;
    private final RideAssignment rides;

    OperatorHandover(DriverAvailability availability, RideAssignment rides) {
        this.availability = availability;
        this.rides = rides;
    }

    /** Vrai si l'événement fait entrer une course en recherche d'un chauffeur. */
    static boolean startsSearch(RideStatusChanged event) {
        return event.toStatus() == RideStatus.RECHERCHE;
    }

    /** Vrai si la course doit basculer chez l'opérateur : aucun chauffeur disponible. */
    static boolean noDriverAvailable(List<AvailableDriver> available) {
        return available.isEmpty();
    }

    @ApplicationModuleListener
    public void on(RideStatusChanged event) {
        if (!startsSearch(event)) {
            return;
        }
        List<AvailableDriver> available = availability.availableDrivers();
        if (!noDriverAvailable(available)) {
            log.info(
                    "Course {} en recherche : {} chauffeur(s) disponible(s), pas de bascule en dispatch opérateur.",
                    event.rideId(),
                    available.size());
            return;
        }
        rides.handOverToOperator(event.rideId());
    }
}
