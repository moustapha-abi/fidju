package sn.fidju.ride;

import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.RealtimePublisher;
import sn.fidju.tracking.RoutingService;
import sn.fidju.tracking.VehiclePositionObserver;
import sn.fidju.tracking.VehiclePositionUpdate;

/**
 * {@code DRIVER_POSITION} sur {@code /topic/rides/{rideId}/driver-position} ({@code docs/api/websocket.md}, section
 * 3.5 ; L1-RID-04) : implémentation, par le module Courses, de la SPI {@link VehiclePositionObserver} du module Suivi
 * ({@code docs/conception/evenements-modules.md}, section 3.4).
 *
 * <p>Appelé par {@code tracking} après la validation du lot de positions, hors transaction et <strong>sur un fil de son
 * exécuteur borné, jamais sur celui de la requête de la tablette</strong> : le fil de la requête n'attend pas
 * l'observateur, donc la lecture de la course (seconde connexion) et le calcul d'itinéraire n'allongent pas la réponse
 * au lot et ne retiennent pas la connexion du lot. Pour un même
 * véhicule, les appels se suivent dans l'ordre des heures de mesure ; une position plus ancienne, en attente quand une
 * plus récente arrive, est remplacée, et une position peut être abandonnée si l'exécuteur est saturé (journalisé sans
 * coordonnée par {@code tracking}). La position traitée est la position en service la plus récente du véhicule. La course active du service du lot est lue en base ({@link
 * RideRepository#findActiveOfShift}) ; sans course active, ou si {@link DriverPositionRules#concerns} dit non, rien
 * n'est publié. Le message ne porte ni vitesse, ni précision, ni identifiant du service ou du véhicule (minimisation).
 *
 * <p>{@code pickupEtaSeconds} : durée d'itinéraire entre la position du véhicule et le départ de la course
 * ({@link RoutingService}), de {@code ACCEPTEE} à {@code SUR_PLACE} ; {@code null} ensuite. Quand l'itinéraire ne peut
 * pas être calculé, la position est publiée quand même, avec {@code pickupEtaSeconds} à {@code null} : cas non écrit
 * dans la section 3.5 de {@code websocket.md} (ETA nul si l'itinéraire n'est pas calculable, cap nul si non envoyé),
 * signalé à l'architecte. La position ne dépend jamais du calcul d'itinéraire.
 *
 * <p>Rien n'est journalisé de la position : ni coordonnée, ni cap.
 */
@Component
class DriverPositionMessages implements VehiclePositionObserver {

    private static final Logger LOG = LoggerFactory.getLogger(DriverPositionMessages.class);

    static final String TYPE = "DRIVER_POSITION";

    private static final String DESTINATION = "/topic/rides/%s/driver-position";

    private final RideRepository rides;
    private final RoutingService routing;
    private final RealtimePublisher publisher;

    DriverPositionMessages(RideRepository rides, RoutingService routing, RealtimePublisher publisher) {
        this.rides = rides;
        this.routing = routing;
        this.publisher = publisher;
    }

    /** Destination STOMP de la position du chauffeur de la course. */
    static String destination(UUID rideId) {
        return DESTINATION.formatted(rideId);
    }

    @Override
    public void onVehiclePosition(VehiclePositionUpdate update) {
        rides.findActiveOfShift(update.shiftId())
                .filter(ride -> DriverPositionRules.concerns(ride, update))
                .ifPresent(ride -> publish(ride, update));
    }

    private void publish(StoredRide ride, VehiclePositionUpdate update) {
        boolean routed = DriverPositionRules.carriesPickupEta(ride.status()) && ride.pickup() != null;
        Integer eta = routed ? pickupEta(ride, update) : null;
        // Le calcul d'itinéraire est un appel réseau hors transaction : la course a pu être annulée ou close pendant
        // ce temps. Elle est relue avant l'envoi pour ne publier aucune position hors des statuts actifs
        // (websocket.md, section 3.5).
        // Le statut relu décide aussi du temps d'arrivée : une course passée à EN_COURSE pendant le calcul n'en porte
        // plus.
        StoredRide current = routed ? reread(ride, update) : ride;
        if (current == null) {
            return;
        }
        Integer published = DriverPositionRules.carriesPickupEta(current.status()) ? eta : null;
        publisher.publishAfterCommit(destination(current.id()), TYPE, data(current, update, published));
    }

    private StoredRide reread(StoredRide ride, VehiclePositionUpdate update) {
        return rides.findActiveOfShift(update.shiftId())
                .filter(current -> current.id().equals(ride.id()))
                .filter(current -> DriverPositionRules.concerns(current, update))
                .orElse(null);
    }

    /** Contenu de {@code DRIVER_POSITION} : le seul point, le cap, l'heure de mesure et le temps d'arrivée. */
    static DriverPositionData data(StoredRide ride, VehiclePositionUpdate update, Integer pickupEtaSeconds) {
        return new DriverPositionData(
                ride.id(), update.point(), update.headingDegrees(), update.recordedAt(), pickupEtaSeconds);
    }

    /**
     * Temps d'arrivée au départ, de {@code ACCEPTEE} à {@code SUR_PLACE} ; {@code null} dans les autres statuts, et
     * quand l'itinéraire n'est pas calculable (service d'itinéraires en panne, délai dépassé, aucun itinéraire).
     */
    private Integer pickupEta(StoredRide ride, VehiclePositionUpdate update) {
        try {
            return routing.route(update.point(), ride.pickup().point()).durationSeconds();
        } catch (RuntimeException e) {
            LOG.warn("Temps d'arrivée non calculé pour la course {} : {}.", ride.id(), e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * Contenu ({@code data}) de {@code DRIVER_POSITION} ({@code websocket.md}, section 3.5). {@code headingDegrees} est
     * {@code null} si la tablette n'a pas envoyé de cap ; {@code pickupEtaSeconds} est {@code null} hors de
     * {@code ACCEPTEE} et {@code SUR_PLACE}, ou si l'itinéraire n'est pas calculable.
     *
     * <p>{@link #toString()} ne montre ni le point ni le cap.
     */
    record DriverPositionData(
            UUID rideId, GeoPoint point, Double headingDegrees, Instant recordedAt, Integer pickupEtaSeconds) {

        @Override
        public String toString() {
            return "DriverPositionData[rideId=" + rideId + ", coordonnées masquées]";
        }
    }
}
