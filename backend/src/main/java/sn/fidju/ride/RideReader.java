package sn.fidju.ride;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import sn.fidju.account.Role;

/**
 * Appelant de {@code getRide} et règle d'accès du contrat : le passager ne voit que ses courses, le chauffeur que celles
 * qui lui sont attribuées ; {@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT} voient toutes les courses. Une
 * course hors du périmètre de l'appelant est rendue comme une course inconnue ({@code 404 RESOURCE_NOT_FOUND}).
 *
 * @param roles rôles du contrat portés par le jeton
 */
record RideReader(UUID userId, Set<Role> roles) {

    /** Rôles du back-office autorisés par {@code getRide}, qui voient toutes les courses. */
    static final Set<Role> BACK_OFFICE = Set.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT);

    RideReader {
        Objects.requireNonNull(userId, "userId");
        roles = Set.copyOf(roles);
    }

    /**
     * Vrai si l'appelant peut voir la course. Rôle {@code PASSENGER} : aucune course n'a encore de passager (seule la
     * course hélée existe, sans compte passager), aucune ne lui est donc visible.
     */
    boolean canRead(StoredRide ride) {
        if (roles.stream().anyMatch(BACK_OFFICE::contains)) {
            return true;
        }
        return roles.contains(Role.DRIVER) && userId.equals(ride.driverId());
    }
}
