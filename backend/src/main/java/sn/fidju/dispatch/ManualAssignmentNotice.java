package sn.fidju.dispatch;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Prévient le chauffeur d'une course que l'opérateur vient de lui attribuer ({@code assignRideManually}, L1-DSP-02) :
 * message {@code RIDE_ASSIGNED} sur sa file personnelle ({@code docs/api/websocket.md}, section 3.6).
 *
 * <p>Écouteur <strong>synchrone</strong> de {@link RideStatusChanged}, dans la transaction du module Courses qui
 * l'a publié (et non {@code @ApplicationModuleListener}, qui s'exécuterait plus tard dans un autre fil) : la vue de la
 * course et sa révision sont lues telles qu'elles sont écrites par cette transition, sans qu'une transition suivante
 * puisse s'y glisser ; le message n'est envoyé qu'après la validation de cette transaction
 * ({@link DispatchRealtime}, composant partagé de publication) et jamais si elle est annulée. Un rejeu de la même
 * {@code Idempotency-Key} ne rejoue pas l'attribution, donc ne publie aucun événement ; un refus (404, 409) n'en publie
 * pas non plus.
 *
 * <p>Seule la transition {@code DISPATCH_OPERATEUR} → {@code ACCEPTEE} faite par un opérateur est concernée : celle du
 * chauffeur qui accepte une proposition ({@code RECHERCHE} → {@code ACCEPTEE}) lui est déjà rendue par sa réponse.
 *
 * <p>Un échec ne remonte jamais à l'attribution : l'opérateur a attribué, la course est écrite ; le message n'est
 * pas rejoué, et aucune route du contrat ne sert aujourd'hui la course en cours du chauffeur. Journaux : identifiants seulement.
 */
@Component
class ManualAssignmentNotice {

    private static final Logger LOG = LoggerFactory.getLogger(ManualAssignmentNotice.class);

    /** Valeur de {@code assignedBy.role} : seul un opérateur attribue à la main (le module Comptes n'est pas une dépendance). */
    private static final String OPERATOR_ROLE = "OPERATOR";

    private final RideQueries rides;
    private final DispatchRealtime realtime;

    ManualAssignmentNotice(RideQueries rides, DispatchRealtime realtime) {
        this.rides = rides;
        this.realtime = realtime;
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

    @EventListener
    public void on(RideStatusChanged event) {
        if (!isManualAssignment(event)) {
            return;
        }
        try {
            Optional<JsonNode> view = rides.findForDriver(event.rideId(), event.driverId(), event.vehicleId());
            if (view.isEmpty()) {
                LOG.warn("Course {} attribuée : vue du chauffeur {} introuvable, message non publié.",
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
        } catch (RuntimeException e) {
            LOG.warn("Course {} attribuée : message au chauffeur {} non préparé ({}).",
                    event.rideId(), event.driverId(), e.getClass().getSimpleName());
        }
    }
}
