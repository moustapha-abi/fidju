package sn.fidju.dispatch;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Prévient le chauffeur d'une course que l'opérateur vient de lui attribuer ({@code assignRideManually}, L1-DSP-02) :
 * message {@code RIDE_ASSIGNED} sur sa file personnelle ({@code docs/api/websocket.md}, section 3.6).
 *
 * <p>Écouteur {@code @TransactionalEventListener(AFTER_COMMIT)} de {@link RideStatusChanged} : il s'exécute dans le fil
 * de l'appelant, <strong>après la validation</strong> de la transaction d'attribution, qui ne peut donc plus être
 * annulée par lui (aucune exception de sa part ne change la réponse 200 ni la course {@code ACCEPTEE}). La vue du
 * chauffeur et sa révision sont lues dans une <strong>nouvelle transaction</strong> en lecture seule
 * ({@code REQUIRES_NEW}), qui voit l'attribution validée ; le message part au commit de cette lecture. Rien n'est
 * envoyé si l'attribution est annulée (l'écouteur ne s'exécute pas), refusée (404, 409 : aucune transition) ou rejouée
 * avec la même {@code Idempotency-Key} (aucune transition, donc aucun événement).
 *
 * <p>Seule la transition {@code DISPATCH_OPERATEUR} → {@code ACCEPTEE} faite par un opérateur est concernée : celle du
 * chauffeur qui accepte une proposition ({@code RECHERCHE} → {@code ACCEPTEE}) lui est déjà rendue par sa réponse. Le
 * message n'est envoyé que si la course est encore {@code ACCEPTEE} pour ce chauffeur sur ce véhicule à la lecture
 * (sinon elle a déjà changé : annulée, ou plus avancée) ; {@code data.revision} est celle de la vue lue.
 *
 * <p>Un échec de lecture ou de préparation, attrapé ici, est journalisé (identifiants et classe de l'erreur) sans autre
 * conséquence et n'est pas rejoué (la livraison se termine) ; aucune route du contrat ne sert aujourd'hui la course en
 * cours du chauffeur. Seul un arrêt du cœur entre la validation et la fin de l'écouteur laisse la livraison au registre
 * de publications de Spring Modulith : elle est alors reprise au démarrage et périodiquement pendant une heure
 * ({@code EventPublicationResubmission}, {@code fidju.events.retry-for}), et le message n'est envoyé que si la course
 * est encore {@code ACCEPTEE} pour ce chauffeur et ce véhicule ; il peut alors arriver deux fois, le client écarte le
 * doublon par la révision ({@code websocket.md}, section 2). Journaux : identifiants seulement.
 */
@Component
class ManualAssignmentNotice {

    private static final Logger LOG = LoggerFactory.getLogger(ManualAssignmentNotice.class);

    /** Valeur de {@code assignedBy.role} : seul un opérateur attribue à la main (le module Comptes n'est pas une dépendance). */
    private static final String OPERATOR_ROLE = "OPERATOR";

    private final RideQueries rides;
    private final DispatchRealtime realtime;
    private final TransactionOperations readTransaction;

    @Autowired
    ManualAssignmentNotice(RideQueries rides, DispatchRealtime realtime, PlatformTransactionManager transactions) {
        this(rides, realtime, newTransactionPerRead(transactions));
    }

    ManualAssignmentNotice(RideQueries rides, DispatchRealtime realtime, TransactionOperations readTransaction) {
        this.rides = rides;
        this.realtime = realtime;
        this.readTransaction = readTransaction;
    }

    private static TransactionOperations newTransactionPerRead(PlatformTransactionManager transactions) {
        TransactionTemplate template = new TransactionTemplate(transactions);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setReadOnly(true);
        return template;
    }

    /** Vrai si l'événement est l'attribution d'une course par un opérateur. */
    static boolean isManualAssignment(RideStatusChanged event) {
        return event.fromStatus() == RideStatus.DISPATCH_OPERATEUR
                && event.toStatus() == RideStatus.ACCEPTEE
                && event.actor() != null
                && event.actor().byOperator()
                && event.driverId() != null
                && event.vehicleId() != null;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(RideStatusChanged event) {
        if (!isManualAssignment(event)) {
            return;
        }
        try {
            readTransaction.executeWithoutResult(status -> publish(event));
        } catch (RuntimeException e) {
            LOG.warn("Course {} attribuée : message au chauffeur {} non publié ({}).",
                    event.rideId(), event.driverId(), e.getClass().getSimpleName());
        }
    }

    /** Dans la nouvelle transaction de lecture : l'envoi est enregistré pour le commit de cette transaction. */
    private void publish(RideStatusChanged event) {
        Optional<JsonNode> view = rides.findForDriver(event.rideId(), event.driverId(), event.vehicleId());
        if (view.isEmpty() || !RideStatus.ACCEPTEE.name().equals(view.get().path("status").asText())) {
            LOG.info("Course {} : plus attribuée au chauffeur {} à la lecture, message non publié.",
                    event.rideId(), event.driverId());
            return;
        }
        realtime.rideAssigned(
                event.driverId(),
                event.vehicleId(),
                event.rideId(),
                view.get().path("revision").asLong(event.revision()),
                event.actor().userId(),
                OPERATOR_ROLE,
                view.get());
    }
}
