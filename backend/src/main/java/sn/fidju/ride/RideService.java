package sn.fidju.ride;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.Role;
import sn.fidju.driver.OpenShift;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.fleet.FleetService;
import sn.fidju.pricing.CurrentFare;
import sn.fidju.pricing.FareService;
import sn.fidju.ride.RideRepository.NewRideEvent;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.ride.RideViews.VehicleSummary;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.ServiceZones;

/**
 * Courses (L1-RID-03, partie 1) : création d'une course hélée et consultation d'une course.
 *
 * <p>La création exige une transaction en cours, celle de {@link RideIdempotency}, qui mémorise la réponse avec la clé
 * {@code Idempotency-Key}. Elle fait tous ses contrôles avant d'écrire, et un refus ({@link RideException}) ne marque
 * pas la transaction comme à annuler : le refus est mémorisé dans la même transaction.
 *
 * <p>Création d'une course hélée ({@code createHailedRide}), dans cet ordre :
 *
 * <ol>
 *   <li>service ouvert du chauffeur, verrouillé par le module Chauffeurs jusqu'à la fin de la transaction (une
 *       fermeture concurrente attend ; deux créations du même chauffeur passent l'une après l'autre) ; aucun :
 *       {@code 409 NO_OPEN_SHIFT} ;
 *   <li>course active du chauffeur ({@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE}) :
 *       {@code 409 RIDE_IN_PROGRESS} ;
 *   <li>arrivée donnée hors de la zone de service : {@code 422 OUTSIDE_SERVICE_AREA} (même règle que
 *       {@code setRideDropoff}) ;
 *   <li>course écrite au statut {@code EN_COURSE} sur le véhicule et le service du chauffeur, jamais sur un véhicule
 *       envoyé par le client ; prix annoncé égal au tarif en vigueur lu dans le module Tarification (ADR 0007) ;
 *       transition écrite dans le journal des événements de course ; événement {@link RideStatusChanged} publié.
 * </ol>
 *
 * <p>Heures : création et prise en charge à l'heure de réception par le serveur, qui seule fait foi. L'heure du geste
 * sur la tablette ({@code occurredAt}) est une information conservée telle quelle sur l'événement de course et dans
 * {@link RideStatusChanged} ; elle n'est jamais un motif de refus, même dans le futur ou avant le début du service
 * (ADR 0015, point 6).
 *
 * <p>Journaux : identifiants de la course, du chauffeur ({@code sub} du compte), du service et du véhicule, et
 * compteurs ; jamais une coordonnée, un libellé de lieu, un nom ni un numéro.
 */
@Service
class RideService {

    private static final Logger log = LoggerFactory.getLogger(RideService.class);

    private final RideRepository rides;
    private final ShiftQueries shifts;
    private final FareService fares;
    private final FleetService fleet;
    private final ServiceZones serviceZones;
    private final IdGenerator ids;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    RideService(
            RideRepository rides,
            ShiftQueries shifts,
            FareService fares,
            FleetService fleet,
            ServiceZones serviceZones,
            IdGenerator ids,
            Clock clock,
            ApplicationEventPublisher events) {
        this.rides = rides;
        this.shifts = shifts;
        this.fares = fares;
        this.fleet = fleet;
        this.serviceZones = serviceZones;
        this.ids = ids;
        this.clock = clock;
        this.events = events;
    }

    /**
     * Course hélée du chauffeur ({@code createHailedRide}).
     *
     * @param pickup départ, déjà contrôlé
     * @param dropoff arrivée déjà contrôlée, ou {@code null}
     * @param occurredAt heure du geste sur la tablette, tronquée, conservée comme information ; ou {@code null}
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = RideException.class)
    public RideView createHailedRide(UUID driverId, GeoPoint pickup, Place dropoff, Instant occurredAt) {
        OpenShift shift = shifts.lockOpenShiftOfDriver(driverId)
                .orElseThrow(() -> new RideException(
                        RideErrorCode.NO_OPEN_SHIFT, "Ouvrez votre service avant de démarrer une course."));
        if (rides.hasActiveRide(driverId)) {
            throw new RideException(RideErrorCode.RIDE_IN_PROGRESS, "Vous avez déjà une course en cours.");
        }
        if (dropoff != null && !serviceZones.isInServiceArea(dropoff.point())) {
            throw new RideException(
                    RideErrorCode.OUTSIDE_SERVICE_AREA, "L'arrivée est en dehors de la zone de service.");
        }

        CurrentFare fare = fares.currentFare();
        Instant now = now();
        StoredRide ride = StoredRide.hailed(ids.newId(), shift, pickup, dropoff, fare, now);
        rides.insert(ride);
        rides.insert(new NewRideEvent(
                ids.newId(),
                ride.id(),
                ride.version(),
                null,
                ride.status(),
                driverId,
                Role.DRIVER.name(),
                occurredAt,
                now));
        log.info(
                "Course hélée {} créée par le chauffeur {} sur le service {} (véhicule {}), version {}, révision {}.",
                ride.id(),
                driverId,
                shift.shiftId(),
                shift.vehicleId(),
                ride.version(),
                ride.revision());
        events.publishEvent(new RideStatusChanged(
                ride.id(),
                ride.version(),
                ride.revision(),
                ride.origin(),
                null,
                ride.status(),
                new RideStatusChanged.Actor(driverId, Role.DRIVER),
                null,
                ride.driverId(),
                ride.vehicleId(),
                ride.shiftId(),
                occurredAt != null ? occurredAt : now));
        return view(ride);
    }

    /**
     * Course vue par le lecteur ({@code getRide}) : vide si elle est inconnue ou hors de son périmètre
     * ({@link RideReader#canRead}), pour que les deux cas reçoivent la même réponse.
     */
    @Transactional(readOnly = true)
    public Optional<RideView> find(UUID rideId, RideReader reader) {
        return rides.findById(rideId).filter(reader::canRead).map(this::view);
    }

    private RideView view(StoredRide ride) {
        // Le véhicule existe toujours : clé étrangère rides_vehicle_fk, et la flotte ne supprime aucun véhicule.
        VehicleSummary vehicle = ride.vehicleId() == null ? null : VehicleSummary.of(fleet.getVehicle(ride.vehicleId()));
        return RideView.of(ride, vehicle);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
