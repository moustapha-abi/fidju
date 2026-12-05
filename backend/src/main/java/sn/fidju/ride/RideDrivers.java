package sn.fidju.ride;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.account.UserDirectory;
import sn.fidju.ride.RideViews.DriverSummary;

/**
 * Chauffeur d'une course ({@code Ride.driver}, schéma {@code DriverSummary}), lu dans l'annuaire des comptes (API
 * publique du module {@code account}, même lecture que le suivi : {@code UserDirectory#findById}).
 *
 * <p>Servi au back-office seulement (identifiant, prénom, nom) ; la vue du passager et celle du chauffeur gardent
 * {@code driver} à {@code null} (numéro à appeler et note : décisions ouvertes, parties suivantes). Course sans
 * chauffeur, ou chauffeur inconnu de l'annuaire : {@code null}, sans erreur.
 */
@Component
class RideDrivers {

    private final UserDirectory users;

    RideDrivers(UserDirectory users) {
        this.users = users;
    }

    /**
     * Chauffeur de {@code ride} vu par {@code reader}. {@code cache} garde les chauffeurs déjà lus pendant la requête
     * (une page de liste ne lit chaque chauffeur qu'une fois).
     */
    DriverSummary of(StoredRide ride, RideReader reader, Map<UUID, Optional<DriverSummary>> cache) {
        if (!reader.isBackOffice() || ride.driverId() == null) {
            return null;
        }
        return cache.computeIfAbsent(ride.driverId(), this::lookup).orElse(null);
    }

    private Optional<DriverSummary> lookup(UUID driverId) {
        return users.findById(driverId).map(user -> new DriverSummary(user.id(), user.firstName(), user.lastName()));
    }
}
