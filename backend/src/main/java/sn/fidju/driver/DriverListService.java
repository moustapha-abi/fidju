package sn.fidju.driver;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.UserDirectory;
import sn.fidju.driver.DriverListViews.Driver;
import sn.fidju.driver.DriverListViews.DriverItem;
import sn.fidju.driver.DriverListViews.DriverPage;
import sn.fidju.driver.DriverListViews.RatedDriver;
import sn.fidju.driver.ShiftViews.VehicleSummary;
import sn.fidju.fleet.FleetService;

/**
 * {@code listDrivers} (L1-DSP-02, partie 2a) : comptes chauffeurs de l'annuaire local (API publique
 * {@link UserDirectory} du module Comptes, jamais Keycloak), avec leur disponibilité, leur service ouvert et son
 * véhicule.
 *
 * <p>Lecture, dans une transaction en lecture seule :
 *
 * <ol>
 *   <li>services ouverts (au plus un par chauffeur et un par véhicule, donc peu nombreux) ;
 *   <li>pour chacun, course active du chauffeur, par la SPI {@link DriverRideActivity} (module {@code ride}) ;
 *   <li>page de l'annuaire triée par nom, prénom puis identifiant, restreinte selon le filtre {@code availability}
 *       ({@link DriverListRules#selection}) ;
 *   <li>véhicule des chauffeurs en service de la page, lu dans le module Flotte.
 * </ol>
 *
 * <p>La note moyenne (ADR 0033, L1-SAF-02) n'est calculée et écrite que pour {@code FLEET_MANAGER} et {@code ADMIN} :
 * {@link DriverRatings} lit le nombre et la somme des notes des 12 mois glissants qui précèdent la lecture, par la SPI
 * {@link DriverRatingProvider} (module {@code safety}), applique le seuil et l'arrondi ; {@code null} sous le seuil.
 * Pour {@code OPERATOR} et {@code SUPPORT}, le fournisseur n'est pas appelé et le champ est absent. Une seule heure de
 * lecture sert à toute la page.
 *
 * <p>Aucun journal : ni nom, ni numéro, ni matricule ne sont écrits.
 */
@Service
class DriverListService {

    private final UserDirectory directory;
    private final ShiftRepository shifts;
    private final FleetService fleet;
    private final ObjectProvider<DriverRideActivity> rideActivities;
    private final DriverRatings ratings;
    private final Clock clock;

    DriverListService(
            UserDirectory directory,
            ShiftRepository shifts,
            FleetService fleet,
            ObjectProvider<DriverRideActivity> rideActivities,
            DriverRatings ratings,
            Clock clock) {
        this.directory = directory;
        this.shifts = shifts;
        this.fleet = fleet;
        this.rideActivities = rideActivities;
        this.ratings = ratings;
        this.clock = clock;
    }

    /**
     * Une page de chauffeurs.
     *
     * @param filter filtre {@code availability}, {@code null} pour tous
     * @param withRating vrai pour écrire {@code averageRating} ({@code FLEET_MANAGER}, {@code ADMIN})
     * @throws DriverException {@code 400 VALIDATION_ERROR} sur un curseur ou une taille de page invalides
     */
    @Transactional(readOnly = true)
    public DriverPage list(DriverAvailabilityStatus filter, String cursor, Integer limit, boolean withRating) {
        int size = ShiftRules.pageLimit(limit);
        UUID after = DriverListCursor.read(cursor);
        // Le curseur ne désigne qu'un compte chauffeur : l'identifiant d'un passager ou d'un compte back-office est
        // refusé comme un curseur illisible, sans révéler l'existence du compte ni le rang de son nom.
        if (after != null && !directory.isDriverAccount(after)) {
            throw DriverListCursor.invalid();
        }

        Map<UUID, ShiftEntity> openShiftByDriver = new HashMap<>();
        for (ShiftEntity shift : shifts.findByStatus(ShiftStatus.OPEN)) {
            openShiftByDriver.put(shift.driverId(), shift);
        }
        Set<UUID> onRide = new HashSet<>();
        for (UUID driverId : openShiftByDriver.keySet()) {
            if (hasActiveRide(driverId)) {
                onRide.add(driverId);
            }
        }

        List<DirectoryUser> rows = directory.findDriversByName(
                DriverListRules.selection(filter, openShiftByDriver.keySet(), onRide), after, size + 1);
        boolean more = rows.size() > size;
        List<DirectoryUser> page = more ? rows.subList(0, size) : rows;

        Instant readAt = clock.instant();
        List<DriverItem> items = page.stream()
                .map(user -> item(
                        user, openShiftByDriver.get(user.id()), onRide.contains(user.id()), withRating, readAt))
                .toList();
        String next = more ? DriverListCursor.of(page.get(page.size() - 1).id()) : null;
        return new DriverPage(items, next);
    }

    private DriverItem item(
            DirectoryUser user, ShiftEntity openShift, boolean hasActiveRide, boolean withRating, Instant readAt) {
        boolean inService = openShift != null;
        Driver driver = new Driver(
                user.id(),
                user.firstName(),
                user.lastName(),
                user.phoneNumber().value(),
                user.employeeNumber(),
                DriverListRules.availability(inService, inService && hasActiveRide),
                inService ? openShift.getId() : null,
                // Le véhicule d'un service existe toujours (clé étrangère shifts_vehicle_fk ; la flotte ne supprime
                // aucun véhicule).
                inService ? VehicleSummary.of(fleet.getVehicle(openShift.vehicleId())) : null,
                user.enabled());
        // Note moyenne : calculée seulement pour FLEET_MANAGER et ADMIN (ADR 0033) ; null sous le seuil de 5 notes.
        return withRating ? RatedDriver.of(driver, ratings.averageAt(user.id(), readAt).orElse(null)) : driver;
    }

    private boolean hasActiveRide(UUID driverId) {
        return rideActivities.orderedStream().anyMatch(activity -> activity.hasActiveRide(driverId));
    }
}
