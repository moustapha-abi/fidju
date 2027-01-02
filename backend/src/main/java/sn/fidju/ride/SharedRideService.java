package sn.fidju.ride;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.PassengerDeletionRequests;
import sn.fidju.account.UserDirectory;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.fleet.FleetService;
import sn.fidju.ride.RideViews.PointView;
import sn.fidju.ride.RideViews.VehicleSummary;
import sn.fidju.tracking.PositionQueries;

/**
 * Lecture publique d'une course partagée ({@code getSharedRide}, L1-RID-04, issue #822). Le lien est retrouvé par le
 * condensat SHA-256 de son jeton. Rien n'est journalisé ici.
 *
 * <p>Un lien inconnu, expiré ({@code expiresAt} atteint), arrêté après la fin de la course ou d'un passager qui a
 * demandé la suppression de son compte donne le même refus : il ne dit ni la course ni la raison.
 */
@Service
class SharedRideService {

    private static final int MIN_TOKEN_LENGTH = 16;
    private static final int MAX_TOKEN_LENGTH = 128;

    private final RideShareLinkRepository links;
    private final RideRepository rides;
    private final RideShareLinkProperties properties;
    private final PassengerDeletionRequests deletions;
    private final UserDirectory users;
    private final FleetService fleet;
    private final ShiftQueries shifts;
    private final PositionQueries positions;
    private final Clock clock;

    SharedRideService(
            RideShareLinkRepository links,
            RideRepository rides,
            RideShareLinkProperties properties,
            PassengerDeletionRequests deletions,
            UserDirectory users,
            FleetService fleet,
            ShiftQueries shifts,
            PositionQueries positions,
            Clock clock) {
        this.links = links;
        this.rides = rides;
        this.properties = properties;
        this.deletions = deletions;
        this.users = users;
        this.fleet = fleet;
        this.shifts = shifts;
        this.positions = positions;
        this.clock = clock;
    }

    /**
     * @param token jeton du lien, ou {@code null}
     * @throws RideException {@code 404 SHARE_LINK_NOT_FOUND}
     */
    @Transactional(readOnly = true)
    public SharedRideView read(String token) {
        if (token == null || token.length() < MIN_TOKEN_LENGTH || token.length() > MAX_TOKEN_LENGTH) {
            throw notFound();
        }
        var link = links.findByTokenHash(RideIdempotency.sha256(token)).orElseThrow(SharedRideService::notFound);
        Instant now = clock.instant();
        if (!now.isBefore(link.expiresAt())) {
            throw notFound();
        }
        StoredRide ride = rides.findById(link.rideId()).orElseThrow(SharedRideService::notFound);
        if (ride.passengerId() != null && deletions.isRequested(ride.passengerId())) {
            throw notFound();
        }
        Instant updatedAt = link.lastTransitionAt() != null ? link.lastTransitionAt() : ride.createdAt();

        if (ride.status() == RideStatus.TERMINEE
                || ride.status() == RideStatus.PAYEE
                || ride.status() == RideStatus.ANNULEE) {
            requireRecentlyEnded(ride, now);
            return SharedRideView.statusOnly(ride.status(), updatedAt);
        }
        if (ride.driverId() == null) {
            return SharedRideView.statusOnly(ride.status(), updatedAt);
        }
        Optional<PositionQueries.VehiclePosition> position = latestPosition(ride.shiftId());
        return new SharedRideView(
                ride.status(),
                users.findById(ride.driverId()).map(DirectoryUser::firstName).orElse(null),
                vehicle(ride.vehicleId()),
                position.map(found -> PointView.of(found.point())).orElse(null),
                position.map(PositionQueries.VehiclePosition::recordedAt).orElse(null),
                updatedAt);
    }

    /**
     * La fenêtre après la fin part du passage à {@code TERMINEE} (le paiement ne la relance pas) ou à {@code ANNULEE}.
     * Sans cette heure, le lien est tenu pour arrêté.
     */
    private void requireRecentlyEnded(StoredRide ride, Instant now) {
        Instant endedAt;
        if (ride.status() == RideStatus.ANNULEE) {
            endedAt = ride.cancellation().at();
        } else {
            endedAt = ride.completedAt();
        }
        if (endedAt == null || !now.isBefore(endedAt.plus(properties.afterRideEnd()))) {
            throw notFound();
        }
    }

    private VehicleSummary vehicle(UUID vehicleId) {
        return vehicleId == null
                ? null
                : fleet.findVehicle(vehicleId).map(VehicleSummary::of).orElse(null);
    }

    /** Position du service de la course seulement, jamais celle d'un autre service du même véhicule. */
    private Optional<PositionQueries.VehiclePosition> latestPosition(UUID shiftId) {
        if (shiftId == null) {
            return Optional.empty();
        }
        return shifts.findShift(shiftId)
                .flatMap(shift -> positions.findLatestOfShift(new PositionQueries.ShiftOnVehicle(
                        shift.vehicleId(), shift.shiftId(), shift.startedAt())));
    }

    private static RideException notFound() {
        return new RideException(RideErrorCode.SHARE_LINK_NOT_FOUND, "Ce lien de partage ne fonctionne pas.");
    }
}
