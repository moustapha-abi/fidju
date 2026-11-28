package sn.fidju.driver;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import sn.fidju.account.DriverSelection;

/**
 * Règles de {@code listDrivers} (L1-DSP-02, partie 2a), sans accès à la base.
 *
 * <ul>
 *   <li><b>Disponibilité</b> : {@code OFF_DUTY} sans service ouvert ; {@code ON_RIDE} en service avec une course
 *       {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} (SPI {@link DriverRideActivity}) ; {@code AVAILABLE}
 *       sinon. Un véhicule en service ne peut pas passer en entretien ni être retiré ({@code VehicleShiftGuard}) : le
 *       statut du véhicule n'entre pas dans cette règle.
 *   <li><b>Note moyenne</b> (ADR 0033, arbitrage du 31 octobre 2026) : écrite pour {@code FLEET_MANAGER} et
 *       {@code ADMIN} seulement ; absente pour {@code OPERATOR} et {@code SUPPORT}. Elle n'entre dans aucun tri ni
 *       filtre.
 * </ul>
 */
final class DriverListRules {

    /** Autorités qui voient la note moyenne des chauffeurs. */
    static final Set<String> RATING_AUTHORITIES = Set.of("ROLE_FLEET_MANAGER", "ROLE_ADMIN");

    private DriverListRules() {}

    static DriverAvailabilityStatus availability(boolean inService, boolean hasActiveRide) {
        if (!inService) {
            return DriverAvailabilityStatus.OFF_DUTY;
        }
        return hasActiveRide ? DriverAvailabilityStatus.ON_RIDE : DriverAvailabilityStatus.AVAILABLE;
    }

    /** Vrai si l'appelant voit la note moyenne : rôle {@code FLEET_MANAGER} ou {@code ADMIN}. */
    static boolean showsRating(Collection<String> authorities) {
        return authorities.stream().anyMatch(RATING_AUTHORITIES::contains);
    }

    /**
     * Comptes chauffeurs à lire dans l'annuaire pour le filtre {@code availability}.
     *
     * @param filter filtre demandé, {@code null} pour tous les chauffeurs
     * @param inService chauffeurs qui ont un service ouvert
     * @param onRide parmi eux, ceux qui ont une course active
     */
    static DriverSelection selection(DriverAvailabilityStatus filter, Set<UUID> inService, Set<UUID> onRide) {
        if (filter == null) {
            return DriverSelection.all();
        }
        return switch (filter) {
            case OFF_DUTY -> DriverSelection.except(inService);
            case ON_RIDE -> DriverSelection.only(inService.stream()
                    .filter(onRide::contains)
                    .collect(Collectors.toUnmodifiableSet()));
            case AVAILABLE -> DriverSelection.only(inService.stream()
                    .filter(driver -> !onRide.contains(driver))
                    .collect(Collectors.toUnmodifiableSet()));
        };
    }
}
