package sn.fidju.ride;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.account.PassengerDeletionGuard;

/**
 * Courses qui font refuser la suppression du compte d'un passager (L1-ACC-03, question 110 du contrat, option C) :
 * course active, ou course {@code TERMINEE} non payée encore dans « Courses non payées » (même borne que
 * {@code listUnpaidRides}, évaluée à l'heure du serveur). La levée du blocage (ADR 0075) n'est pas encore au contrat.
 */
@Component
class PassengerAccountDeletionGuard implements PassengerDeletionGuard {

    private final RideRepository rides;
    private final UnpaidRideListing listing;
    private final Clock clock;

    PassengerAccountDeletionGuard(RideRepository rides, UnpaidRideListing listing, Clock clock) {
        this.rides = rides;
        this.listing = listing;
        this.clock = clock;
    }

    @Override
    public Optional<Blocker> blockerFor(UUID passengerId) {
        if (rides.hasActiveRideOfPassenger(passengerId)) {
            return Optional.of(Blocker.RIDE_IN_PROGRESS);
        }
        Duration stay = Duration.ofHours(24L * listing.unpaidRideListingDays());
        if (rides.hasUnpaidRideOfPassengerEndedSince(passengerId, clock.instant().minus(stay))) {
            return Optional.of(Blocker.RIDE_UNPAID);
        }
        return Optional.empty();
    }
}
