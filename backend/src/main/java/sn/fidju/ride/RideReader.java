package sn.fidju.ride;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import sn.fidju.account.Role;

/**
 * Appelant de {@code getRide} et {@code listRides}, et règle d'accès du contrat : le passager ne voit que ses courses,
 * le chauffeur que celles qui lui sont attribuées ; {@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT} voient
 * toutes les courses. Une course hors du périmètre de l'appelant est rendue comme une course inconnue
 * ({@code 404 RESOURCE_NOT_FOUND}) et n'entre dans aucune page de la liste.
 *
 * <p><strong>Tablette appelante</strong> (contrat 3.2.0, ADR 0038 point 4, ADR 0040 point 5) : le chauffeur ne voit et
 * n'annule que les courses rattachées au véhicule de la tablette d'où il appelle ; une course d'un autre véhicule est
 * traitée comme inconnue. Sans véhicule appelant (tablette libre, ou lecteur construit sans tablette), il n'en voit
 * aucune.
 *
 * @param roles rôles du contrat portés par le jeton
 * @param callingVehicleId véhicule de la tablette appelante, pour le rôle {@code DRIVER} ; {@code null} sinon
 */
record RideReader(UUID userId, Set<Role> roles, UUID callingVehicleId) {

    /** Rôles du back-office autorisés par {@code getRide} et {@code listRides}, qui voient toutes les courses. */
    static final Set<Role> BACK_OFFICE = Set.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT);

    /**
     * Lecteur des messages de {@code /topic/fleet/rides} ({@code docs/api/websocket.md}, section 3.2) : le courtier en
     * mémoire envoie le même message à tous les abonnés du back-office, donc une seule vue, celle que {@code getRide}
     * sert à {@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT} (minimisation identique, la vue ne dépendant que
     * de l'appartenance au back-office). Compte nul : ce lecteur ne sert qu'à construire la vue, jamais à contrôler un
     * accès ni à journaliser.
     */
    static final RideReader FLEET_RIDES_AUDIENCE = new RideReader(new UUID(0L, 0L), BACK_OFFICE);

    RideReader {
        Objects.requireNonNull(userId, "userId");
        roles = Set.copyOf(roles);
    }

    /** Lecteur sans tablette appelante (back-office, passager) : un chauffeur ainsi construit ne voit aucune course. */
    RideReader(UUID userId, Set<Role> roles) {
        this(userId, roles, null);
    }

    /** Vrai si la course est rattachée au véhicule de la tablette appelante. */
    boolean isOnCallingVehicle(StoredRide ride) {
        return callingVehicleId != null && callingVehicleId.equals(ride.vehicleId());
    }

    /** Vrai si l'appelant a un rôle du back-office : il voit toutes les courses. */
    boolean isBackOffice() {
        return roles.stream().anyMatch(BACK_OFFICE::contains);
    }

    /** Vrai si l'appelant voit seulement ses courses de chauffeur. */
    boolean isDriverOnly() {
        return !isBackOffice() && roles.contains(Role.DRIVER);
    }

    /**
     * Vrai si l'appelant porte le rôle {@code SUPPORT} : son accès aux trajets des passagers est journalisé (contrat,
     * {@code listRides}), même s'il porte aussi un autre rôle du back-office.
     */
    boolean isSupport() {
        return roles.contains(Role.SUPPORT);
    }

    /**
     * Vrai si l'appelant reçoit l'identifiant du compte auteur ({@code Actor.userId}) des événements du journal d'une
     * course ({@code listRideEvents}) : le back-office et le chauffeur, comme l'auteur d'une annulation
     * ({@code Ride.cancellation.cancelledBy.userId}) que {@code getRide} leur sert. Le contrat ne dit rien pour le
     * passager : lecture la plus restrictive, aucun identifiant (question ouverte, voir le README du cœur).
     */
    boolean seesActorAccounts() {
        return isBackOffice() || roles.contains(Role.DRIVER);
    }

    /**
     * Vrai si l'appelant peut voir la course. Rôle {@code PASSENGER} : la lecture de ses courses ({@code getRide},
     * {@code listRides}) n'est pas encore réalisée (suite de L1-RID-01, après la commande {@code createPassengerRide}),
     * aucune course ne lui est donc visible.
     */
    boolean canRead(StoredRide ride) {
        if (isBackOffice()) {
            return true;
        }
        return roles.contains(Role.DRIVER) && userId.equals(ride.driverId()) && isOnCallingVehicle(ride);
    }
}
