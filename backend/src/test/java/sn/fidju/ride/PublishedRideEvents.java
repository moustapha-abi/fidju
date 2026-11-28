package sn.fidju.ride;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.event.EventListener;

/**
 * Configuration de test : relève tout {@link RideStatusChanged} publié, quel que soit le fil. La bascule en dispatch
 * opérateur publie le sien dans le fil de l'écouteur asynchrone, que {@code ApplicationEvents} ne voit pas de façon
 * fiable. Écouteur synchrone et non transactionnel : il n'entre pas au registre de publications de Spring Modulith.
 * À importer ({@code @Import(PublishedRideEvents.class)}).
 */
@TestConfiguration(proxyBeanMethods = false)
class PublishedRideEvents {

    private final List<RideStatusChanged> recorded = new CopyOnWriteArrayList<>();

    @EventListener
    public void record(RideStatusChanged event) {
        recorded.add(event);
    }

    /** Événements de la course, dans l'ordre de publication. */
    List<RideStatusChanged> of(String rideId) {
        return recorded.stream()
                .filter(event -> event.rideId().toString().equals(rideId))
                .toList();
    }
}
