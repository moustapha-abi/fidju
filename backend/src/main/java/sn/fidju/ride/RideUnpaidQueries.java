package sn.fidju.ride;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.Role;
import sn.fidju.fleet.FleetService;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.ride.RideViews.VehicleSummary;

/**
 * Implémentation de l'API publique {@link RideQueries} : courses non payées lues dans la table {@code rides}
 * ({@link RideRepository#findUnpaidPage}), rendues dans la vue {@code Ride} de {@code getRide}
 * ({@link RideView#of}), convertie en arbre JSON par le même {@link ObjectMapper} que les réponses REST : le module
 * appelant la sert telle quelle, sans connaître les classes internes du module.
 */
@Component
class RideUnpaidQueries implements RideQueries {

    /**
     * Lecteur administrateur : compte nul, comme {@link RideReader#FLEET_RIDES_AUDIENCE}, qui ne sert qu'à construire la
     * vue, jamais à contrôler un accès ni à journaliser.
     */
    static final RideReader ADMIN_AUDIENCE = new RideReader(new UUID(0L, 0L), Set.of(Role.ADMIN));

    private final RideRepository rides;
    private final FleetService fleet;
    private final ObjectMapper mapper;

    RideUnpaidQueries(RideRepository rides, FleetService fleet, ObjectMapper mapper) {
        this.rides = rides;
        this.fleet = fleet;
        this.mapper = mapper;
    }

    @Override
    @Transactional(readOnly = true)
    public List<UnpaidRide> findUnpaidRides(
            UnpaidRideCriteria criteria, UnpaidRidePosition after, int limit, Viewer viewer) {
        Objects.requireNonNull(criteria, "criteria");
        Objects.requireNonNull(viewer, "viewer");
        if (limit < 1) {
            throw new IllegalArgumentException("Taille de lecture invalide.");
        }
        RideReader reader = viewer == Viewer.BACK_OFFICE ? RideReader.FLEET_RIDES_AUDIENCE : ADMIN_AUDIENCE;
        Map<UUID, VehicleSummary> vehicles = new HashMap<>();
        List<UnpaidRide> found = new ArrayList<>();
        for (RideRepository.UnpaidRideRow row : rides.findUnpaidPage(criteria, after, limit)) {
            StoredRide ride = row.ride();
            // Le véhicule existe toujours : clé étrangère rides_vehicle_fk, et la flotte ne supprime aucun véhicule.
            VehicleSummary vehicle = ride.vehicleId() == null
                    ? null
                    : vehicles.computeIfAbsent(ride.vehicleId(), id -> VehicleSummary.of(fleet.getVehicle(id)));
            RideView view = RideView.of(ride, vehicle, reader);
            found.add(new UnpaidRide(
                    ride.id(),
                    ride.paymentMethod().name(),
                    ride.shiftId(),
                    row.endedAt(),
                    view.mobilePaymentDeadlineAt(),
                    mapper.valueToTree(view)));
        }
        return List.copyOf(found);
    }
}
