package sn.fidju.driver;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.account.DriverOwnRatingProvider;
import sn.fidju.shared.BusinessZone;

/**
 * Note du chauffeur vue par lui-même (ADR 0033, SPI {@link DriverOwnRatingProvider} du module Comptes) : le calcul de
 * {@link DriverRatings}, sur la fenêtre close au dernier passage de minuit du fuseau métier. Ni tâche planifiée ni table.
 */
@Component
class DriverOwnRating implements DriverOwnRatingProvider {

    private final DriverRatings ratings;
    private final BusinessZone zone;
    private final Clock clock;

    DriverOwnRating(DriverRatings ratings, BusinessZone zone, Clock clock) {
        this.ratings = ratings;
        this.zone = zone;
        this.clock = clock;
    }

    @Override
    public Optional<BigDecimal> ownAverage(UUID driverId) {
        return ratings.averageAt(
                driverId, zone.today(clock).atStartOfDay(zone.zoneId()).toInstant());
    }
}
