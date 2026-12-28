package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;
import sn.fidju.driver.OpenShift;
import sn.fidju.pricing.CurrentFare;
import sn.fidju.ride.HailedRideRequest.PointBody;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.shared.GeoPoint;

/**
 * Règles de l'annulation ({@code cancelRide}, L1-RID-04, partie 1) sans base ni contexte Spring : statuts annulables,
 * droit d'annuler selon le rôle, contrôle du corps, empreinte d'idempotence, transition vers {@code ANNULEE}, vue de
 * l'annulation et masquage du motif et de la position dans les {@code toString()}.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires, motifs inventés, identifiants tirés au hasard.
 */
class RideCancellationRulesTests {

    private static final Instant NOW = Instant.parse("2026-10-31T09:00:00Z");
    private static final UUID DRIVER = UUID.randomUUID();
    private static final UUID VEHICLE = UUID.randomUUID();
    private static final UUID SHIFT = UUID.randomUUID();
    private static final String REASON = "Motif fictif de test";

    // ---------------------------------------------------------------- statuts annulables

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void aRideIsCancellableUntilPickUp(RideStatus status) {
        boolean expected = switch (status) {
            case DEMANDEE, RECHERCHE, DISPATCH_OPERATEUR, ACCEPTEE, SUR_PLACE -> true;
            default -> false;
        };
        assertThat(RideRules.isCancellable(status)).as(status.name()).isEqualTo(expected);
    }

    // ---------------------------------------------------------------- droit d'annuler

    @Test
    void theOperatorCancelsEveryRide() {
        UUID operator = UUID.randomUUID();
        assertThat(RideRules.cancellationRole(new RideReader(operator, Set.of(Role.OPERATOR)), ride(RideStatus.ACCEPTEE)))
                .contains(Role.OPERATOR);
    }

    @Test
    void theDriverCancelsOnlyTheRidesAssignedToHim() {
        StoredRide ride = ride(RideStatus.ACCEPTEE);
        assertThat(RideRules.cancellationRole(new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE), ride))
                .contains(Role.DRIVER);
        assertThat(RideRules.cancellationRole(new RideReader(UUID.randomUUID(), Set.of(Role.DRIVER), VEHICLE), ride))
                .isEmpty();
        // Règle « Tablette appelante » : depuis la tablette d'un autre véhicule, ou sans véhicule, rien.
        assertThat(RideRules.cancellationRole(new RideReader(DRIVER, Set.of(Role.DRIVER), UUID.randomUUID()), ride))
                .isEmpty();
        assertThat(RideRules.cancellationRole(new RideReader(DRIVER, Set.of(Role.DRIVER)), ride)).isEmpty();
        // Course sans chauffeur (RECHERCHE) : aucun chauffeur ne l'annule.
        assertThat(RideRules.cancellationRole(new RideReader(DRIVER, Set.of(Role.DRIVER)), unassigned()))
                .isEmpty();
    }

    /** « Ses courses » : celles dont {@code rides.passenger_id} est son compte, comme pour {@code getRide}. */
    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "ACCEPTEE", "SUR_PLACE"})
    void aPassengerCancelsOnlyTheRidesLinkedToHisAccount(RideStatus status) {
        UUID passenger = UUID.randomUUID();
        StoredRide own = appRide(status, passenger);
        RideReader owner = new RideReader(passenger, Set.of(Role.PASSENGER));

        assertThat(RideRules.cancellationRole(owner, own)).contains(Role.PASSENGER);
        assertThat(owner.canRead(own)).isTrue();
        // Course d'un autre passager : hors du périmètre, rendue comme une course inconnue.
        assertThat(RideRules.cancellationRole(new RideReader(UUID.randomUUID(), Set.of(Role.PASSENGER)), own))
                .isEmpty();
        // Course sans compte passager (saisie par l'opérateur ou hélée) : jamais annulable par un passager.
        assertThat(RideRules.cancellationRole(owner, ride(status))).isEmpty();
        assertThat(RideRules.cancellationRole(owner, unassigned())).isEmpty();
        assertThat(RideRules.cancellationRole(
                        new RideReader(UUID.randomUUID(), Set.of(Role.PASSENGER)), appRide(status, null)))
                .isEmpty();
    }

    /** Un passager peut annuler une course non encore attribuée, qui n'a ni chauffeur ni véhicule. */
    @Test
    void aPassengerCancelsHisRideBeforeAnyDriverIsAssigned() {
        UUID passenger = UUID.randomUUID();
        StoredRide searching = unassignedAppRide(passenger);

        assertThat(RideRules.cancellationRole(new RideReader(passenger, Set.of(Role.PASSENGER)), searching))
                .contains(Role.PASSENGER);
    }

    /**
     * Appelant à plusieurs rôles : {@code OPERATOR} puis {@code DRIVER} gardent leur priorité ; un appelant qui porte
     * {@code DRIVER} ou un rôle du back-office en plus de {@code PASSENGER} n'est pas lu comme passager, exactement
     * comme pour {@code getRide} ({@link RideReader#isPassengerOnly}).
     */
    @Test
    void thePassengerRoleNeverTakesOverTheOtherRoles() {
        UUID passenger = UUID.randomUUID();
        StoredRide own = appRide(RideStatus.ACCEPTEE, passenger);

        assertThat(RideRules.cancellationRole(new RideReader(passenger, Set.of(Role.PASSENGER, Role.OPERATOR)), own))
                .contains(Role.OPERATOR);
        // Chauffeur de la course et passager à la fois (jeton de développement) : DRIVER l'emporte.
        StoredRide ownAndDriven = appRide(RideStatus.ACCEPTEE, DRIVER);
        assertThat(RideRules.cancellationRole(
                        new RideReader(DRIVER, Set.of(Role.PASSENGER, Role.DRIVER), VEHICLE), ownAndDriven))
                .contains(Role.DRIVER);
        // Le chauffeur qui n'est pas celui de la course n'annule pas la sienne comme passager : même 404 que getRide.
        UUID otherDriver = UUID.randomUUID();
        StoredRide ownOfOtherDriver = appRide(RideStatus.ACCEPTEE, otherDriver);
        RideReader dual = new RideReader(otherDriver, Set.of(Role.PASSENGER, Role.DRIVER), VEHICLE);
        assertThat(dual.canRead(ownOfOtherDriver)).isFalse();
        assertThat(RideRules.cancellationRole(dual, ownOfOtherDriver)).isEmpty();
        assertThat(RideRules.cancellationRole(
                        new RideReader(passenger, Set.of(Role.PASSENGER, Role.FLEET_MANAGER)), own))
                .isEmpty();
    }

    /** Le passager auteur est journalisé à son nom, avec le rôle {@code PASSENGER} ; la course garde son compte passager. */
    @Test
    void aPassengerCancellationIsRecordedInHisNameWithTheRolePassenger() {
        UUID passenger = UUID.randomUUID();
        StoredRide ride = appRide(RideStatus.SUR_PLACE, passenger);

        StoredRide cancelled = ride.cancelled(passenger, Role.PASSENGER, REASON, NOW);

        assertThat(cancelled.status()).isEqualTo(RideStatus.ANNULEE);
        assertThat(cancelled.passengerId()).isEqualTo(passenger);
        assertThat(cancelled.cancellation())
                .isEqualTo(new StoredRide.Cancellation(passenger, Role.PASSENGER, REASON, RideStatus.SUR_PLACE, NOW));
    }

    /**
     * Vue de l'annulation par le passager, selon le lecteur : le chauffeur ne reçoit aucun identifiant de compte
     * passager (ni {@code passenger.id}, ni {@code cancelledBy.userId}) ; le back-office reçoit le compte de l'auteur ;
     * le passager ne reçoit que le rôle de l'auteur (ADR 0076, décision 3).
     */
    @Test
    void thePassengerAuthorAccountIsHiddenFromTheDriverView() {
        UUID passenger = UUID.randomUUID();
        StoredRide cancelled = appRide(RideStatus.ACCEPTEE, passenger).cancelled(passenger, Role.PASSENGER, REASON, NOW);

        RideView asDriver = RideView.of(cancelled, null, RideReader.driverOf(DRIVER, VEHICLE));
        RideView asBackOffice = RideView.of(cancelled, null, new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR)));
        RideView asPassenger = RideView.of(cancelled, null, RideReader.passengerOf(passenger));

        assertThat(asDriver.cancellation().cancelledBy().userId()).isNull();
        assertThat(asDriver.cancellation().cancelledBy().role()).isEqualTo("PASSENGER");
        assertThat(asDriver.passenger().id()).isNull();
        assertThat(asBackOffice.cancellation().cancelledBy().userId()).isEqualTo(passenger);
        assertThat(asBackOffice.cancellation().cancelledBy().role()).isEqualTo("PASSENGER");
        assertThat(asPassenger.cancellation().cancelledBy().userId()).isNull();
        assertThat(asPassenger.cancellation().cancelledBy().role()).isEqualTo("PASSENGER");
        assertThat(asPassenger.passenger().id()).isEqualTo(passenger);
    }

    /** Les rôles hors x-roles sont refusés par la sécurité ; la règle ne leur donne de toute façon aucun droit. */
    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET"})
    void noOtherRoleCancels(Role role) {
        assertThat(RideRules.cancellationRole(new RideReader(DRIVER, Set.of(role)), ride(RideStatus.ACCEPTEE)))
                .isEmpty();
    }

    @Test
    void theOperatorRoleWinsWhenTheCallerAlsoDrives() {
        assertThat(RideRules.cancellationRole(
                        new RideReader(DRIVER, Set.of(Role.DRIVER, Role.OPERATOR)), ride(RideStatus.ACCEPTEE)))
                .contains(Role.OPERATOR);
    }

    // ---------------------------------------------------------------- corps RideCancellation

    @Test
    void aValidBodyIsKeptAsReceived() {
        Instant occurredAt = Instant.parse("2026-10-31T08:59:59.123456Z");
        RideCancellationOrder order = RideRules.cancellation(
                new RideCancellationRequest(" " + REASON + " ", new PointBody(0.1, 0.2), occurredAt));

        assertThat(order.reason()).isEqualTo(" " + REASON + " ");
        assertThat(order.position()).isEqualTo(new GeoPoint(0.1, 0.2));
        assertThat(order.occurredAt()).isEqualTo(Instant.parse("2026-10-31T08:59:59.123Z"));
    }

    @Test
    void positionAndOccurredAtAreOptional() {
        RideCancellationOrder order = RideRules.cancellation(new RideCancellationRequest(REASON, null, null));
        assertThat(order.position()).isNull();
        assertThat(order.occurredAt()).isNull();
    }

    @Test
    void theReasonIsRequired() {
        assertRefusedOn(null, null);
        assertRefusedOn(new RideCancellationRequest(null, null, null), "reason");
        assertRefusedOn(new RideCancellationRequest("", null, null), "reason");
    }

    @Test
    void theReasonHasAtMost500Characters() {
        // 500 caractères, dont certains hors du plan de base (deux unités UTF-16 chacun) : accepté.
        String atLimit = "é".repeat(250) + "😀".repeat(250);
        assertThat(RideRules.cancellation(new RideCancellationRequest(atLimit, null, null)).reason())
                .isEqualTo(atLimit);
        assertRefusedOn(new RideCancellationRequest("m".repeat(501), null, null), "reason");
    }

    @Test
    void controlCharactersOtherThanTabAndLineBreaksAreRefusedInTheReason() {
        for (String control : new String[] {"\u0000", "\u0007", "\u001b", "\u007f", "\u0085", "\u009f"}) {
            assertRefusedOn(new RideCancellationRequest("Motif" + control + "fictif", null, null), "reason");
        }
        String allowed = "Motif\tfictif\nsur deux lignes\r\n";
        assertThat(RideRules.cancellation(new RideCancellationRequest(allowed, null, null)).reason())
                .isEqualTo(allowed);
    }

    @Test
    void anInvalidPositionIsRefusedOnItsField() {
        assertRefusedOn(new RideCancellationRequest(REASON, new PointBody(91.0, 0.2), null), "position.lat");
        assertRefusedOn(new RideCancellationRequest(REASON, new PointBody(0.1, null), null), "position.lng");
    }

    // ---------------------------------------------------------------- empreinte d'idempotence

    @Test
    void theFingerprintCoversTheRideAndTheWholeBody() {
        UUID rideId = UUID.randomUUID();
        RideCancellationOrder order = new RideCancellationOrder(REASON, new GeoPoint(0.1, 0.2), NOW);
        String base = RideRules.fingerprint(rideId, order);

        assertThat(RideRules.fingerprint(rideId, new RideCancellationOrder(REASON, new GeoPoint(0.1, 0.2), NOW)))
                .isEqualTo(base);
        assertThat(RideRules.fingerprint(UUID.randomUUID(), order)).isNotEqualTo(base);
        assertThat(RideRules.fingerprint(rideId, new RideCancellationOrder("Autre motif", new GeoPoint(0.1, 0.2), NOW)))
                .isNotEqualTo(base);
        assertThat(RideRules.fingerprint(rideId, new RideCancellationOrder(REASON, null, NOW))).isNotEqualTo(base);
        assertThat(RideRules.fingerprint(rideId, new RideCancellationOrder(REASON, new GeoPoint(0.1, 0.3), NOW)))
                .isNotEqualTo(base);
        assertThat(RideRules.fingerprint(rideId, new RideCancellationOrder(REASON, new GeoPoint(0.1, 0.2), null)))
                .isNotEqualTo(base);
    }

    // ---------------------------------------------------------------- transition vers ANNULEE

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "ACCEPTEE", "SUR_PLACE"})
    void aCancelledRideKeepsItsCancellation(RideStatus from) {
        UUID author = UUID.randomUUID();
        StoredRide ride = ride(from);

        StoredRide cancelled = ride.cancelled(author, Role.OPERATOR, REASON, NOW);

        assertThat(cancelled.status()).isEqualTo(RideStatus.ANNULEE);
        assertThat(cancelled.version()).isEqualTo(ride.version() + 1);
        assertThat(cancelled.revision()).isEqualTo(ride.revision() + 1);
        assertThat(cancelled.driverId()).isEqualTo(ride.driverId());
        assertThat(cancelled.cancellation())
                .isEqualTo(new StoredRide.Cancellation(author, Role.OPERATOR, REASON, from, NOW));
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"EN_COURSE", "TERMINEE", "PAYEE", "ANNULEE"})
    void aRideTakenInChargeOrClosedCannotBeCancelled(RideStatus from) {
        StoredRide ride = from == RideStatus.ANNULEE
                ? ride(RideStatus.RECHERCHE).cancelled(UUID.randomUUID(), Role.OPERATOR, REASON, NOW)
                : ride(from);
        assertThatThrownBy(() -> ride.cancelled(UUID.randomUUID(), Role.OPERATOR, REASON, NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anOrdinaryTransitionCannotCancelNorCarryACancellation() {
        assertThatThrownBy(() -> ride(RideStatus.RECHERCHE).movedTo(RideStatus.ANNULEE))
                .isInstanceOf(IllegalArgumentException.class);
        StoredRide ride = ride(RideStatus.RECHERCHE);
        assertThatThrownBy(() -> withStatus(ride, RideStatus.ANNULEE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> withStatus(
                        ride,
                        RideStatus.RECHERCHE,
                        new StoredRide.Cancellation(DRIVER, Role.DRIVER, REASON, RideStatus.ACCEPTEE, NOW)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------------------------------------------------------------- vue de l'annulation

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "DRIVER"})
    void everyReaderOfTheRideSeesTheCancellation(Role role) {
        UUID operator = UUID.randomUUID();
        StoredRide cancelled = ride(RideStatus.SUR_PLACE).cancelled(operator, Role.OPERATOR, REASON, NOW);
        RideReader reader = role == Role.DRIVER
                ? new RideReader(DRIVER, Set.of(role), VEHICLE)
                : new RideReader(UUID.randomUUID(), Set.of(role));
        assertThat(reader.canRead(cancelled)).isTrue();

        RideView view = RideView.of(cancelled, null, reader);

        assertThat(view.status()).isEqualTo(RideStatus.ANNULEE);
        assertThat(view.cancelledAt()).isEqualTo(NOW);
        assertThat(view.cancellation().cancelledBy().userId()).isEqualTo(operator);
        assertThat(view.cancellation().cancelledBy().role()).isEqualTo("OPERATOR");
        assertThat(view.cancellation().cancelledBy().displayName()).isNull();
        assertThat(view.cancellation().reason()).isEqualTo(REASON);
        assertThat(view.cancellation().fromStatus()).isEqualTo(RideStatus.SUR_PLACE);
        assertThat(view.cancellation().cancelledAt()).isEqualTo(NOW);
    }

    @Test
    void aRideThatIsNotCancelledHasNoCancellation() {
        RideView view = RideView.of(ride(RideStatus.ACCEPTEE), null, new RideReader(DRIVER, Set.of(Role.DRIVER)));
        assertThat(view.cancellation()).isNull();
        assertThat(view.cancelledAt()).isNull();
    }

    // ---------------------------------------------------------------- motif et position masqués

    @Test
    void noToStringRevealsTheReasonNorThePosition() {
        RideCancellationRequest request =
                new RideCancellationRequest(REASON, new PointBody(0.4242424242, 0.7373737373), NOW);
        RideCancellationOrder order = RideRules.cancellation(request);
        StoredRide cancelled = ride(RideStatus.ACCEPTEE).cancelled(DRIVER, Role.DRIVER, REASON, NOW);
        RideView view = RideView.of(cancelled, null, new RideReader(DRIVER, Set.of(Role.DRIVER)));
        RideIdempotency.Call call = new RideIdempotency.Call(
                DRIVER, UUID.randomUUID(), "cancelRide", RideRules.fingerprint(cancelled.id(), order), 200, "/");

        for (Object value : new Object[] {
            request, order, cancelled, cancelled.cancellation(), view, view.cancellation(), call
        }) {
            assertThat(value.toString())
                    .as(value.getClass().getSimpleName())
                    .doesNotContain(REASON)
                    .doesNotContain("0.4242")
                    .doesNotContain("0.7373");
        }
    }

    // ---------------------------------------------------------------- outils

    /** Course hélée du chauffeur {@link #DRIVER}, recopiée au statut voulu (attribuée, sans annulation). */
    private static StoredRide ride(RideStatus status) {
        StoredRide hailed = StoredRide.hailed(
                UUID.randomUUID(),
                new OpenShift(SHIFT, DRIVER, VEHICLE, NOW, null),
                new GeoPoint(0.1, 0.2),
                null,
                new CurrentFare(UUID.randomUUID(), 500L),
                NOW);
        return withStatus(hailed, status, null);
    }

    /** Course de l'app du passager (ou sans compte si {@code null}), attribuée au chauffeur {@link #DRIVER}. */
    private static StoredRide appRide(RideStatus status, UUID passengerId) {
        StoredRide base = ride(status);
        return new StoredRide(
                base.id(), RideOrigin.APP, status, 3L, 4L, base.driverId(), base.vehicleId(), base.shiftId(),
                base.pickup(), base.dropoff(), base.fareId(), base.announcedPriceXof(), base.discountXof(),
                base.amountDueXof(), base.paymentMethod(), null, null, null, base.createdAt(), base.acceptedAt(),
                base.arrivedAt(), base.startedAt(), base.completedAt(), null, null, passengerId, null, null);
    }

    /** Course de l'app du passager, en recherche : ni chauffeur, ni véhicule, ni service. */
    private static StoredRide unassignedAppRide(UUID passengerId) {
        StoredRide base = unassigned();
        return new StoredRide(
                base.id(), RideOrigin.APP, RideStatus.RECHERCHE, 2L, 2L, null, null, null, base.pickup(),
                base.dropoff(), base.fareId(), base.announcedPriceXof(), base.discountXof(), base.amountDueXof(),
                base.paymentMethod(), null, null, null, base.createdAt(), null, null, null, null, null, null,
                passengerId, null, null);
    }

    /** Course sans chauffeur, au statut {@code RECHERCHE}. */
    private static StoredRide unassigned() {
        StoredRide ride = ride(RideStatus.RECHERCHE);
        return new StoredRide(
                ride.id(), RideOrigin.OPERATEUR, RideStatus.RECHERCHE, 2L, 2L, null, null, null, ride.pickup(),
                ride.dropoff(), ride.fareId(), ride.announcedPriceXof(), ride.discountXof(), ride.amountDueXof(),
                ride.paymentMethod(), null, null, null, ride.createdAt(), null, null, null, null, null);
    }

    private static StoredRide withStatus(StoredRide ride, RideStatus status, StoredRide.Cancellation cancellation) {
        return new StoredRide(
                ride.id(), ride.origin(), status, 3L, 4L, ride.driverId(), ride.vehicleId(), ride.shiftId(),
                ride.pickup(), ride.dropoff(), ride.fareId(), ride.announcedPriceXof(), ride.discountXof(),
                ride.amountDueXof(), ride.paymentMethod(), ride.customer(), ride.priceEstimateId(), ride.driverNote(),
                ride.createdAt(), ride.acceptedAt(), ride.arrivedAt(), ride.startedAt(), ride.completedAt(),
                cancellation);
    }

    private static void assertRefusedOn(RideCancellationRequest request, String field) {
        assertThatThrownBy(() -> RideRules.cancellation(request))
                .isInstanceOfSatisfying(RideException.class, e -> {
                    assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                    assertThat(e.getMessage()).doesNotContain(REASON).doesNotContain("m".repeat(20));
                });
    }
}
