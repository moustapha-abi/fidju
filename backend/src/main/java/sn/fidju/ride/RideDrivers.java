package sn.fidju.ride;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.UserDirectory;
import sn.fidju.driver.DriverRatings;
import sn.fidju.ride.RideViews.DriverSummary;
import sn.fidju.ride.RideViews.PassengerDriver;
import sn.fidju.ride.RideViews.StaffDriver;

/**
 * Chauffeur d'une course ({@code Ride.driver}, schéma {@code DriverSummary}), lu dans l'annuaire des comptes (API
 * publique du module {@code account}, même lecture que le suivi : {@code UserDirectory#findById}).
 *
 * <p>Deux vues, selon le lecteur :
 *
 * <ul>
 *   <li>back-office : identifiant, prénom, nom ({@link StaffDriver}), à tout statut ;
 *   <li>passager de la course : identifiant, prénom et note moyenne ({@link PassengerDriver}), pendant
 *       {@code ACCEPTEE}, {@code SUR_PLACE} et {@code EN_COURSE} seulement ({@link RideRules#passengerSeesDriver},
 *       ADR 0033). La note vient de l'API publique du module {@code driver} ({@link DriverRatings}) : même calcul que
 *       {@code listDrivers} (12 mois glissants à l'instant de la lecture, seuil de 5 notes, arrondi entier), jamais
 *       dupliqué ici ; {@code null} sous le seuil. Ni nom de famille, ni numéro, ni nombre de notes.
 * </ul>
 *
 * <p>Le chauffeur lui-même ne voit pas {@code driver} ({@code null}). Course sans chauffeur, ou chauffeur inconnu de
 * l'annuaire : {@code null}, sans erreur (et sans lecture de note). Aucun journal.
 */
@Component
class RideDrivers {

    private final UserDirectory users;
    private final DriverRatings ratings;
    private final Clock clock;

    RideDrivers(UserDirectory users, DriverRatings ratings, Clock clock) {
        this.users = users;
        this.ratings = ratings;
        this.clock = clock;
    }

    /**
     * Mémoire d'une requête : chaque chauffeur n'est lu qu'une fois dans l'annuaire, sa note qu'une fois, à un même
     * instant de lecture (une page de liste ne lit pas la note du même chauffeur pour chaque course). À créer par
     * requête ou par message, jamais gardée au-delà.
     */
    final class Lookups {

        private final Instant readAt = clock.instant();
        private final Map<UUID, Optional<DirectoryUser>> directory = new HashMap<>();
        private final Map<UUID, Optional<BigDecimal>> averages = new HashMap<>();

        private Optional<DirectoryUser> user(UUID driverId) {
            return directory.computeIfAbsent(driverId, users::findById);
        }

        private BigDecimal average(UUID driverId) {
            return averages.computeIfAbsent(driverId, id -> ratings.averageAt(id, readAt)).orElse(null);
        }
    }

    Lookups lookups() {
        return new Lookups();
    }

    /** Chauffeur de {@code ride} vu par {@code reader}, {@code lookups} gardant ce qui a déjà été lu pendant la requête. */
    DriverSummary of(StoredRide ride, RideReader reader, Lookups lookups) {
        UUID driverId = ride.driverId();
        if (driverId == null) {
            return null;
        }
        if (reader.isBackOffice()) {
            return lookups.user(driverId)
                    .map(user -> (DriverSummary) new StaffDriver(user.id(), user.firstName(), user.lastName()))
                    .orElse(null);
        }
        if (reader.isPassengerOnly() && RideRules.passengerSeesDriver(ride.status())) {
            return lookups.user(driverId)
                    .map(user -> (DriverSummary)
                            new PassengerDriver(user.id(), user.firstName(), lookups.average(driverId)))
                    .orElse(null);
        }
        return null;
    }
}
