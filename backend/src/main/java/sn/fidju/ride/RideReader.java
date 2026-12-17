package sn.fidju.ride;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import sn.fidju.account.Role;
import sn.fidju.shared.PassengerAccountMask;

/**
 * Appelant de {@code getRide}, {@code listRides} et {@code listRideEvents}, et règle d'accès du contrat : le passager
 * ne voit que ses courses (celles dont {@code rides.passenger_id} est son compte : jamais une course hélée ni saisie par
 * l'opérateur, qui n'ont pas de compte passager), le chauffeur que celles qui lui sont attribuées ; {@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT} voient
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

    /**
     * Lecteur des messages de {@code /topic/rides/{rideId}/status} destinés au passager ({@code docs/api/websocket.md},
     * section 3.4) : le passager de la course, avec le seul rôle {@code PASSENGER}, donc la vue que {@code getRide} lui
     * sert (même minimisation, {@link #isPassengerOnly}).
     */
    static RideReader passengerOf(UUID passengerId) {
        return new RideReader(passengerId, Set.of(Role.PASSENGER));
    }

    /**
     * Lecteur des messages de {@code /topic/rides/{rideId}/status} destinés au chauffeur ({@code docs/api/websocket.md},
     * section 3.4) : le chauffeur attribué, avec le seul rôle {@code DRIVER} et le véhicule de sa tablette, donc la vue
     * que {@code getRide} lui sert (même minimisation, identifiant du compte passager masqué : {@link
     * #hidesPassengerAccount}).
     */
    static RideReader driverOf(UUID driverId, UUID vehicleId) {
        return new RideReader(driverId, Set.of(Role.DRIVER), vehicleId);
    }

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
     * Vrai si l'appelant ne lit que ses courses de passager : rôle {@code PASSENGER} sans rôle du back-office ni
     * {@code DRIVER} (comme pour {@link #isDriverOnly}, le chauffeur l'emporte sur un jeton de développement qui porte
     * les deux). C'est le lecteur de la vue minimisée du passager.
     */
    boolean isPassengerOnly() {
        return !isBackOffice() && !roles.contains(Role.DRIVER) && roles.contains(Role.PASSENGER);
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
     * passager : lecture la plus restrictive, aucun identifiant de compte auteur, ni dans le journal ni dans
     * {@code cancelledBy} (le compte auteur peut être celui du chauffeur ou d'un opérateur ; question ouverte, voir le
     * README du cœur).
     */
    boolean seesActorAccounts() {
        return isBackOffice() || roles.contains(Role.DRIVER);
    }

    /**
     * Vrai si l'appelant ne doit pas recevoir l'identifiant du compte d'un auteur de rôle {@code authorRole} : le
     * chauffeur ne reçoit jamais celui d'un passager (ADR 0069, décision 3 ; contrat 3.15.0). Le back-office et le
     * passager ne sont pas concernés ici.
     */
    boolean hidesAccountOf(String authorRole) {
        return hidesPassengerAccount() && Role.PASSENGER.name().equals(authorRole);
    }

    /**
     * Vrai si l'appelant ne doit pas recevoir le motif d'une annulation dont l'auteur a le rôle {@code authorRole} : le
     * passager ne reçoit jamais le motif saisi par le chauffeur ou l'opérateur (ADR 0084, décision 3 ; contrat 3.25.0),
     * mais relit le sien (auteur {@code PASSENGER}). Le back-office et le chauffeur ne sont pas concernés. Règle unique,
     * appliquée à la construction de toute vue {@code Ride} et {@code RideEvent} (REST, messages STOMP, lectures des
     * autres modules), donc aussi à la première réponse d'une opération rejouable.
     *
     * @param authorRole rôle de l'auteur de l'annulation ({@code cancelledBy.role}, {@code actor.role})
     */
    boolean hidesCancellationReasonOf(String authorRole) {
        return isPassengerOnly() && !Role.PASSENGER.name().equals(authorRole);
    }

    /** Vrai si la vue de l'appelant est celle du chauffeur ({@link PassengerAccountMask#appliesTo}, règle unique). */
    boolean hidesPassengerAccount() {
        return PassengerAccountMask.appliesTo(
                roles.stream().map(Role::name).collect(Collectors.toUnmodifiableSet()));
    }

    /**
     * Vrai si l'appelant peut voir la course. Rôle {@code PASSENGER} : seulement une course dont le compte passager est
     * le sien ({@code rides.passenger_id} égal au {@code sub} du jeton) ; une course sans compte passager (hélée, saisie
     * par l'opérateur) ou d'un autre passager est hors de son périmètre, rendue comme une course inconnue.
     */
    boolean canRead(StoredRide ride) {
        if (isBackOffice()) {
            return true;
        }
        if (isPassengerOnly()) {
            return userId.equals(ride.passengerId());
        }
        return roles.contains(Role.DRIVER) && userId.equals(ride.driverId()) && isOnCallingVehicle(ride);
    }
}
