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
import sn.fidju.driver.AvailableDriver;
import sn.fidju.driver.OpenShift;
import sn.fidju.pricing.CurrentFare;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.shared.GeoPoint;

/**
 * Règles de la bascule en dispatch opérateur et de l'attribution manuelle (L1-DSP-02, partie 1) sans base ni contexte
 * Spring : statuts concernés, contrôle du corps {@code ManualAssignment}, empreinte d'idempotence, transition vers
 * {@code ACCEPTEE}, vue de la course attribuée et curseur de la file des demandes sans chauffeur.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires, identifiants tirés au hasard.
 */
class OperatorDispatchRulesTests {

    private static final Instant CREATED = Instant.parse("2026-11-01T07:00:00Z");
    private static final Instant NOW = Instant.parse("2026-11-01T07:05:00.123Z");
    private static final UUID DRIVER = UUID.randomUUID();
    private static final UUID VEHICLE = UUID.randomUUID();
    private static final UUID SHIFT = UUID.randomUUID();

    // ---------------------------------------------------------------- statuts

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void onlyASearchingRideIsHandedOverToTheOperator(RideStatus status) {
        assertThat(RideRules.mayHandOverToOperator(status)).as(status.name()).isEqualTo(status == RideStatus.RECHERCHE);
    }

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void onlyARideInDispatchOperateurAwaitsTheOperator(RideStatus status) {
        assertThat(RideRules.isAwaitingOperator(status))
                .as(status.name())
                .isEqualTo(status == RideStatus.DISPATCH_OPERATEUR);
    }

    // ---------------------------------------------------------------- corps ManualAssignment

    @Test
    void theChosenDriverIsRequired() {
        UUID driver = UUID.randomUUID();
        assertThat(RideRules.manualAssignment(new ManualAssignmentRequest(driver))).isEqualTo(driver);

        assertThatThrownBy(() -> RideRules.manualAssignment(new ManualAssignmentRequest(null)))
                .isInstanceOfSatisfying(RideException.class, e -> {
                    assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("driverId");
                });
        assertThatThrownBy(() -> RideRules.manualAssignment(null))
                .isInstanceOfSatisfying(RideException.class, e -> {
                    assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isNull();
                });
    }

    @Test
    void theFingerprintDependsOnTheRideAndTheDriver() {
        UUID ride = UUID.randomUUID();
        UUID driver = UUID.randomUUID();

        assertThat(RideRules.assignmentFingerprint(ride, driver)).isEqualTo(RideRules.assignmentFingerprint(ride, driver));
        assertThat(RideRules.assignmentFingerprint(ride, driver))
                .isNotEqualTo(RideRules.assignmentFingerprint(ride, UUID.randomUUID()))
                .isNotEqualTo(RideRules.assignmentFingerprint(UUID.randomUUID(), driver));
    }

    @Test
    void theErrorCodesAreThoseOfTheContract() {
        assertThat(RideErrorCode.RIDE_NOT_AWAITING_OPERATOR.httpStatus()).isEqualTo(409);
        assertThat(RideErrorCode.DRIVER_NOT_AVAILABLE.httpStatus()).isEqualTo(409);
    }

    // ---------------------------------------------------------------- transitions

    @Test
    void aRideHandedOverMovesToDispatchOperateurWithoutDriver() {
        StoredRide searching = unassigned(RideStatus.RECHERCHE);

        StoredRide awaiting = searching.movedTo(RideStatus.DISPATCH_OPERATEUR);

        assertThat(awaiting.status()).isEqualTo(RideStatus.DISPATCH_OPERATEUR);
        assertThat(awaiting.version()).isEqualTo(3L);
        assertThat(awaiting.revision()).isEqualTo(3L);
        assertThat(awaiting.driverId()).isNull();
        assertThat(awaiting.acceptedAt()).isNull();
    }

    @Test
    void anAssignedRideTakesTheDriverHisVehicleAndHisShift() {
        StoredRide awaiting = unassigned(RideStatus.DISPATCH_OPERATEUR);

        StoredRide accepted = awaiting.assigned(new AvailableDriver(DRIVER, VEHICLE, SHIFT), NOW);

        assertThat(accepted.status()).isEqualTo(RideStatus.ACCEPTEE);
        assertThat(accepted.version()).isEqualTo(3L);
        assertThat(accepted.revision()).isEqualTo(3L);
        assertThat(accepted.driverId()).isEqualTo(DRIVER);
        assertThat(accepted.vehicleId()).isEqualTo(VEHICLE);
        assertThat(accepted.shiftId()).isEqualTo(SHIFT);
        assertThat(accepted.acceptedAt()).isEqualTo(NOW);
        assertThat(accepted.startedAt()).isNull();
        assertThat(accepted.cancellation()).isNull();
        // Le reste de la course est repris tel quel.
        assertThat(accepted.id()).isEqualTo(awaiting.id());
        assertThat(accepted.amountDueXof()).isEqualTo(awaiting.amountDueXof());
        assertThat(accepted.createdAt()).isEqualTo(CREATED);

        RideView view = RideView.of(accepted, null, new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR)));
        assertThat(view.acceptedAt()).isEqualTo(NOW);
        assertThat(view.shiftId()).isEqualTo(SHIFT);
        // Vue construite sans chauffeur résolu : driver à null (le chauffeur est servi par RideDrivers).
        assertThat(view.driver()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"DISPATCH_OPERATEUR", "ANNULEE"}, mode = EnumSource.Mode.EXCLUDE)
    void onlyARideAwaitingTheOperatorIsAssigned(RideStatus status) {
        StoredRide ride = unassigned(status);

        assertThatThrownBy(() -> ride.assigned(new AvailableDriver(DRIVER, VEHICLE, SHIFT), NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anAvailableDriverHasHisIdentifiers() {
        assertThatThrownBy(() -> new AvailableDriver(null, VEHICLE, SHIFT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AvailableDriver(DRIVER, null, SHIFT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AvailableDriver(DRIVER, VEHICLE, null)).isInstanceOf(NullPointerException.class);
    }

    // ---------------------------------------------------------------- curseur de la file

    @Test
    void theQueueCursorIsReadBackAndIsNotTheCursorOfTheRideList() {
        UUID id = UUID.randomUUID();

        String cursor = RideCursor.ofUnassigned(CREATED, id);

        assertThat(RideCursor.readUnassigned(cursor)).isEqualTo(new RideCursor.Key(CREATED, id));
        assertThat(RideCursor.readUnassigned(null)).isNull();
        assertThat(RideCursor.readUnassigned("")).isNull();
        assertRefusedOnCursor(() -> RideCursor.read(cursor));
        assertRefusedOnCursor(() -> RideCursor.readUnassigned(RideCursor.of(CREATED, id)));
        assertRefusedOnCursor(() -> RideCursor.readUnassigned("pas-un-curseur"));
    }

    // ---------------------------------------------------------------- outils

    /** Course sans chauffeur au statut voulu, version et révision à 2, créée à {@link #CREATED}. */
    private static StoredRide unassigned(RideStatus status) {
        StoredRide hailed = StoredRide.hailed(
                UUID.randomUUID(),
                new OpenShift(SHIFT, DRIVER, VEHICLE, CREATED, null),
                new GeoPoint(0.1, 0.2),
                null,
                new CurrentFare(UUID.randomUUID(), 500L),
                CREATED);
        return new StoredRide(
                hailed.id(), RideOrigin.OPERATEUR, status, 2L, 2L, null, null, null, hailed.pickup(),
                hailed.dropoff(), hailed.fareId(), hailed.announcedPriceXof(), hailed.discountXof(),
                hailed.amountDueXof(), hailed.paymentMethod(), null, null, null, CREATED, null, null, null, null,
                null);
    }

    private static void assertRefusedOnCursor(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(RideException.class, e -> {
            assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
            assertThat(e.field()).isEqualTo("cursor");
        });
    }
}
