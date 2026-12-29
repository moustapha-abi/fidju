package sn.fidju.ride;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.fleet.FleetService;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.ride.RideViews.VehicleSummary;
import sn.fidju.shared.PhoneNumber;

/**
 * Implémentation de l'API publique {@link RideQueries} : statut et personnes d'une course ({@link #findParties},
 * identifiants seulement) ; courses non payées lues dans la table {@code rides}
 * ({@link RideRepository#findUnpaidPage}), rendues dans la vue {@code Ride} de {@code getRide}
 * ({@link RideView#of}), convertie en arbre JSON par le même {@link ObjectMapper} que les réponses REST : le module
 * appelant la sert telle quelle, sans connaître les classes internes du module.
 */
@Component
class RideUnpaidQueries implements RideQueries {

    private final RideRepository rides;
    private final FleetService fleet;
    private final ObjectMapper mapper;
    private final RideDrivers drivers;

    private final UserDirectory users;

    RideUnpaidQueries(
            RideRepository rides, FleetService fleet, ObjectMapper mapper, RideDrivers drivers, UserDirectory users) {
        this.users = users;
        this.rides = rides;
        this.fleet = fleet;
        this.mapper = mapper;
        this.drivers = drivers;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RideSearch> findSearch(UUID rideId) {
        Objects.requireNonNull(rideId, "rideId");
        // Une course anonymisée (V38) n'a plus de départ : elle n'est plus cherchée.
        return rides.findById(rideId)
                .filter(ride -> ride.pickup() != null)
                .map(ride -> new RideSearch(ride.id(), ride.status(), ride.pickup().point()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OfferedRide> findOffered(UUID rideId) {
        Objects.requireNonNull(rideId, "rideId");
        // Une course anonymisée (V38) n'a plus de départ : elle n'est plus proposée.
        return rides.findById(rideId)
                .filter(ride -> ride.pickup() != null)
                .map(ride -> new OfferedRide(
                        ride.id(),
                        ride.status(),
                        offeredPlace(ride.pickup()),
                        offeredPlace(ride.dropoff()),
                        ride.announcedPriceXof(),
                        ride.amountDueXof(),
                        ride.paymentMethod().name()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<JsonNode> findForDriver(UUID rideId, UUID driverId, UUID vehicleId) {
        Objects.requireNonNull(rideId, "rideId");
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(vehicleId, "vehicleId");
        RideReader reader = new RideReader(driverId, Set.of(Role.DRIVER), vehicleId);
        return rides.findById(rideId)
                .filter(ride -> RideRules.isAssignedDriverOnCallingVehicle(reader, ride))
                .map(ride -> mapper.valueToTree(
                        RideView.of(ride, VehicleSummary.of(fleet.getVehicle(ride.vehicleId())), reader)));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ReceiptRide> findReceiptRide(UUID rideId) {
        Objects.requireNonNull(rideId, "rideId");
        return rides.findById(rideId)
                .map(ride -> new ReceiptRide(
                        ride.id(),
                        ride.status(),
                        ride.passengerId(),
                        ride.startedAt(),
                        ride.completedAt(),
                        ride.pickup() == null ? null : ride.pickup().label(),
                        ride.dropoff() == null ? null : ride.dropoff().label(),
                        ride.announcedPriceXof(),
                        ride.discountXof(),
                        ride.paymentMethod().name(),
                        ride.paid() == null
                                ? null
                                : new Settlement(
                                        ride.paid().paymentId(), ride.paid().finalPriceXof(), ride.paid().at())));
    }

    private static OfferedPlace offeredPlace(Place place) {
        return place == null ? null : new OfferedPlace(place.point(), place.label(), place.landmarkId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RideParties> findParties(UUID rideId) {
        Objects.requireNonNull(rideId, "rideId");
        // passengerId : compte du passager d'une course commandée depuis l'app (migration V39), nul pour une course
        // hélée ou saisie par l'opérateur.
        return rides.findById(rideId)
                .map(ride -> new RideParties(
                        ride.id(),
                        ride.status(),
                        ride.passengerId(),
                        ride.driverId(),
                        ride.vehicleId(),
                        ride.shiftId()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PhoneNumber> findOperatorCustomerPhone(UUID rideId) {
        Objects.requireNonNull(rideId, "rideId");
        // Le numéro n'existe que pour une course saisie par l'opérateur ; il est effacé à l'anonymisation (V38).
        return rides.findById(rideId)
                .filter(ride -> ride.origin() == RideOrigin.OPERATEUR)
                .map(StoredRide::customer)
                .map(Customer::phone);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PhoneNumber> findReceiptRecipient(UUID rideId) {
        Objects.requireNonNull(rideId, "rideId");
        return rides.findById(rideId).flatMap(ride -> switch (ride.origin()) {
            case OPERATEUR -> Optional.ofNullable(ride.customer()).map(Customer::phone);
            case APP -> Optional.ofNullable(ride.passengerId())
                    .flatMap(users::findById)
                    .filter(DirectoryUser::enabled)
                    .map(DirectoryUser::phoneNumber);
            case HELEE -> Optional.empty();
        });
    }

    @Override
    @Transactional(readOnly = true)
    public List<UnpaidRide> findUnpaidRides(UnpaidRideCriteria criteria, UnpaidRidePosition after, int limit) {
        Objects.requireNonNull(criteria, "criteria");
        if (limit < 1) {
            throw new IllegalArgumentException("Taille de lecture invalide.");
        }
        // Une seule vue pour OPERATOR, FLEET_MANAGER, SUPPORT et ADMIN : celle du back-office, numéro du client compris
        // (décision du product owner titulaire du 12 novembre 2026).
        RideReader reader = RideReader.FLEET_RIDES_AUDIENCE;
        Map<UUID, VehicleSummary> vehicles = new HashMap<>();
        RideDrivers.Lookups driverCache = drivers.lookups();
        List<UnpaidRide> found = new ArrayList<>();
        for (RideRepository.UnpaidRideRow row : rides.findUnpaidPage(criteria, after, limit)) {
            StoredRide ride = row.ride();
            // Le véhicule existe toujours : clé étrangère rides_vehicle_fk, et la flotte ne supprime aucun véhicule.
            VehicleSummary vehicle = ride.vehicleId() == null
                    ? null
                    : vehicles.computeIfAbsent(ride.vehicleId(), id -> VehicleSummary.of(fleet.getVehicle(id)));
            RideView view = RideView.of(ride, vehicle, drivers.of(ride, reader, driverCache), reader);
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
