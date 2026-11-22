package sn.fidju.dispatch;

import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import sn.fidju.ride.RideAssignment;

/**
 * {@link RideAssignment} des tests du registre de publications : délègue au vrai module Courses (bean
 * {@code rideService}), après un crochet réglé par le test, qui peut retenir l'écouteur de la bascule ou le faire
 * échouer. Déclaré {@link Primary} par {@link Beans} : l'écouteur {@code OperatorHandover} le reçoit à la
 * place du vrai.
 */
final class ControllableRideAssignment implements RideAssignment {

    /** Action exécutée avant chaque bascule, dans le fil et la transaction de l'écouteur. */
    @FunctionalInterface
    interface Hook {
        void beforeHandOver(UUID rideId) throws Exception;
    }

    private static final Hook NOTHING = rideId -> {};

    private final RideAssignment real;
    private volatile Hook hook = NOTHING;

    ControllableRideAssignment(RideAssignment real) {
        this.real = real;
    }

    void beforeHandOver(Hook hook) {
        this.hook = hook;
    }

    void reset() {
        this.hook = NOTHING;
    }

    @Override
    public boolean handOverToOperator(UUID rideId) {
        try {
            hook.beforeHandOver(rideId);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return real.handOverToOperator(rideId);
    }

    @Override
    public DriverAssignment assign(UUID rideId, UUID driverId, UUID vehicleId, UUID shiftId, Instant occurredAt) {
        return real.assign(rideId, driverId, vehicleId, shiftId, occurredAt);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Beans {

        @Bean
        @Primary
        ControllableRideAssignment controllableRideAssignment(@Qualifier("rideService") RideAssignment real) {
            return new ControllableRideAssignment(real);
        }
    }
}
