package sn.fidju.ride;

import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.account.RideRealtimeAccess;

/**
 * Implémentation, par le module Courses, de la SPI {@link RideRealtimeAccess} du module Comptes : ce que le contrôle
 * d'accès STOMP lit d'une course pour autoriser {@code /topic/rides/{rideId}/driver-position}
 * ({@code docs/api/websocket.md}, sections 3.5 et 4). Lu en base à chaque abonnement, sans cache.
 *
 * <p>Passager : sa course seulement (compte du passager qui l'a commandée, {@code passenger_id}), et seulement
 * {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} ({@link DriverPositionRules#publishes}). Une course hélée ou
 * saisie par l'opérateur n'a pas de passager : aucun compte n'y est admis.
 *
 * <p>{@code /topic/rides/{rideId}/status} (section 3.4) : le passager suit sa course, à tout statut (section 4 :
 * « sa course », sans condition de statut), pour recevoir l'annulation, la fin de course et le paiement comme les étapes
 * de suivi.
 */
@Component
class RideRealtimeAccessPolicy implements RideRealtimeAccess {

    private final RideRepository rides;

    RideRealtimeAccessPolicy(RideRepository rides) {
        this.rides = rides;
    }

    @Override
    public boolean rideExists(UUID rideId) {
        return rides.findById(rideId).isPresent();
    }

    @Override
    public boolean passengerMayFollowDriver(UUID passengerId, UUID rideId) {
        return rides.findById(rideId)
                .filter(ride -> passengerId.equals(ride.passengerId()))
                .filter(ride -> DriverPositionRules.publishes(ride.status()))
                .isPresent();
    }

    @Override
    public boolean passengerMayFollowStatus(UUID passengerId, UUID rideId) {
        return rides.findById(rideId)
                .filter(ride -> passengerId.equals(ride.passengerId()))
                .isPresent();
    }
}
