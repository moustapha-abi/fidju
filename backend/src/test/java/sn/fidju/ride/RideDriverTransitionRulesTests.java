package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;
import sn.fidju.ride.HailedRideRequest.PointBody;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Règles des transitions du chauffeur ({@code markRideArrived} et {@code startRide}, L1-RID-04, partie 3a) sans base ni
 * contexte Spring : statuts de départ admis, droit du chauffeur attribué sur la tablette du véhicule de la course,
 * contrôle du corps {@code RideTransition}, empreinte d'idempotence, transitions de {@link StoredRide}, numéro du
 * passager selon le statut (ADR 0019) et masquage de la position dans les {@code toString()}.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires, numéro de test, nom inventé, identifiants tirés
 * au hasard.
 */
class RideDriverTransitionRulesTests {

    private static final Instant CREATED = Instant.parse("2026-11-06T08:00:00Z");
    private static final Instant ACCEPTED = Instant.parse("2026-11-06T08:01:00Z");
    private static final Instant NOW = Instant.parse("2026-11-06T08:05:00Z");
    private static final UUID DRIVER = UUID.randomUUID();
    private static final UUID VEHICLE = UUID.randomUUID();
    private static final UUID SHIFT = UUID.randomUUID();
    private static final String PHONE = "+221700000008";
    private static final String NAME = "Client Fictif Transition";

    // ---------------------------------------------------------------- statuts de départ

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void theDriverMarksHisArrivalOnlyFromAccepted(RideStatus status) {
        assertThat(RideRules.mayMarkArrived(status)).as(status.name()).isEqualTo(status == RideStatus.ACCEPTEE);
    }

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void theDriverStartsTheRideOnlyFromOnSite(RideStatus status) {
        assertThat(RideRules.mayStart(status)).as(status.name()).isEqualTo(status == RideStatus.SUR_PLACE);
    }

    // ---------------------------------------------------------------- chauffeur attribué, tablette appelante

    @Test
    void onlyTheAssignedDriverFromTheTabletOfTheRideVehicleMovesTheRide() {
        StoredRide ride = ride(RideStatus.ACCEPTEE);

        assertThat(RideRules.isAssignedDriverOnCallingVehicle(new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE), ride))
                .isTrue();
        // Autre chauffeur, sur le même véhicule.
        assertThat(RideRules.isAssignedDriverOnCallingVehicle(
                        new RideReader(UUID.randomUUID(), Set.of(Role.DRIVER), VEHICLE), ride))
                .isFalse();
        // Règle « Tablette appelante » : depuis la tablette d'un autre véhicule, ou sans véhicule appelant.
        assertThat(RideRules.isAssignedDriverOnCallingVehicle(
                        new RideReader(DRIVER, Set.of(Role.DRIVER), UUID.randomUUID()), ride))
                .isFalse();
        assertThat(RideRules.isAssignedDriverOnCallingVehicle(new RideReader(DRIVER, Set.of(Role.DRIVER)), ride))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = "DRIVER", mode = EnumSource.Mode.EXCLUDE)
    void noOtherRoleMovesTheRide(Role role) {
        assertThat(RideRules.isAssignedDriverOnCallingVehicle(
                        new RideReader(DRIVER, Set.of(role), VEHICLE), ride(RideStatus.ACCEPTEE)))
                .as(role.name())
                .isFalse();
    }

    @Test
    void aRideWithoutDriverIsMovedByNoDriver() {
        StoredRide unassigned = new StoredRide(
                UUID.randomUUID(), RideOrigin.OPERATEUR, RideStatus.DISPATCH_OPERATEUR, 3L, 3L, null, null, null,
                new Place(new GeoPoint(0.1, 0.2), null, null), null, UUID.randomUUID(), 500L, 0L, 500L,
                PaymentMethod.CASH, customer(), UUID.randomUUID(), null, CREATED, null, null, null, null, null);

        assertThat(RideRules.isAssignedDriverOnCallingVehicle(
                        new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE), unassigned))
                .isFalse();
    }

    // ---------------------------------------------------------------- corps RideTransition

    @Test
    void theBodyIsOptional() {
        assertThat(RideRules.transition(null)).isEqualTo(RideTransitionOrder.EMPTY);
        RideTransitionOrder empty = RideRules.transition(new RideTransitionRequest(null, null));
        assertThat(empty.position()).isNull();
        assertThat(empty.occurredAt()).isNull();
    }

    @Test
    void aValidBodyIsKeptAndTheGestureTimeTruncated() {
        RideTransitionOrder order = RideRules.transition(new RideTransitionRequest(
                new PointBody(0.1, 0.2), Instant.parse("2026-11-06T08:04:59.123456Z")));

        assertThat(order.position()).isEqualTo(new GeoPoint(0.1, 0.2));
        assertThat(order.occurredAt()).isEqualTo(Instant.parse("2026-11-06T08:04:59.123Z"));
    }

    @Test
    void anInvalidPositionIsRefusedOnItsField() {
        assertRefusedOn(new PointBody(91.0, 0.2), "position.lat");
        assertRefusedOn(new PointBody(-90.5, 0.2), "position.lat");
        assertRefusedOn(new PointBody(0.1, 180.5), "position.lng");
        assertRefusedOn(new PointBody(Double.NaN, 0.2), "position.lat");
        assertRefusedOn(new PointBody(null, 0.2), "position.lat");
        assertRefusedOn(new PointBody(0.1, null), "position.lng");
    }

    // ---------------------------------------------------------------- empreinte d'idempotence

    @Test
    void theFingerprintCoversTheRideTheTabletThePositionAndTheGestureTime() {
        UUID rideId = UUID.randomUUID();
        UUID tablet = UUID.randomUUID();
        Instant gesture = Instant.parse("2026-11-06T08:04:59.123Z");
        RideTransitionOrder order = new RideTransitionOrder(new GeoPoint(0.1, 0.2), gesture);
        String base = RideRules.fingerprint(rideId, tablet, order);

        // Corps absent et corps vide : la même requête.
        assertThat(RideRules.fingerprint(rideId, tablet, RideRules.transition(null)))
                .isEqualTo(RideRules.fingerprint(
                        rideId, tablet, RideRules.transition(new RideTransitionRequest(null, null))));
        assertThat(RideRules.fingerprint(rideId, tablet, new RideTransitionOrder(new GeoPoint(0.1, 0.2), gesture)))
                .isEqualTo(base);
        assertThat(List.of(
                        RideRules.fingerprint(UUID.randomUUID(), tablet, order),
                        // Autre tablette (ADR 0040, point 5), ou aucune.
                        RideRules.fingerprint(rideId, UUID.randomUUID(), order),
                        RideRules.fingerprint(rideId, null, order),
                        RideRules.fingerprint(rideId, tablet, new RideTransitionOrder(new GeoPoint(0.1, 0.3), gesture)),
                        RideRules.fingerprint(rideId, tablet, new RideTransitionOrder(null, gesture)),
                        RideRules.fingerprint(rideId, tablet, new RideTransitionOrder(new GeoPoint(0.1, 0.2), null))))
                .doesNotContain(base)
                .doesNotHaveDuplicates();
    }

    // ---------------------------------------------------------------- transitions de StoredRide

    @Test
    void theArrivalMovesTheRideOnSiteAndKeepsEverythingElse() {
        StoredRide accepted = ride(RideStatus.ACCEPTEE);

        StoredRide onSite = accepted.arrived(NOW);

        assertThat(onSite.status()).isEqualTo(RideStatus.SUR_PLACE);
        assertThat(onSite.version()).isEqualTo(accepted.version() + 1);
        assertThat(onSite.revision()).isEqualTo(accepted.revision() + 1);
        assertThat(onSite.arrivedAt()).isEqualTo(NOW);
        assertThat(onSite.startedAt()).isNull();
        assertThat(onSite.acceptedAt()).isEqualTo(ACCEPTED);
        assertThat(onSite.driverId()).isEqualTo(DRIVER);
        assertThat(onSite.vehicleId()).isEqualTo(VEHICLE);
        assertThat(onSite.shiftId()).isEqualTo(SHIFT);
        assertThat(onSite.customer()).isEqualTo(accepted.customer());
        assertThat(onSite.cancellation()).isNull();
    }

    @Test
    void theStartMovesTheRideInProgressAndKeepsTheArrivalTime() {
        StoredRide onSite = ride(RideStatus.ACCEPTEE).arrived(ACCEPTED.plusSeconds(60));

        StoredRide started = onSite.started(NOW);

        assertThat(started.status()).isEqualTo(RideStatus.EN_COURSE);
        assertThat(started.version()).isEqualTo(onSite.version() + 1);
        assertThat(started.revision()).isEqualTo(onSite.revision() + 1);
        assertThat(started.arrivedAt()).isEqualTo(ACCEPTED.plusSeconds(60));
        assertThat(started.startedAt()).isEqualTo(NOW);
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = "ACCEPTEE", mode = EnumSource.Mode.EXCLUDE)
    void theArrivalIsImpossibleFromAnotherStatus(RideStatus status) {
        assertThatThrownBy(() -> ride(status).arrived(NOW)).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = "SUR_PLACE", mode = EnumSource.Mode.EXCLUDE)
    void theStartIsImpossibleFromAnotherStatus(RideStatus status) {
        assertThatThrownBy(() -> ride(status).started(NOW)).isInstanceOf(IllegalStateException.class);
    }

    // ---------------------------------------------------------------- numéro du passager (ADR 0019)

    @Test
    void theDriverSeesTheCustomerNumberOnSiteButNoLongerOnceTheRideHasStarted() {
        RideReader driver = new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE);
        StoredRide onSite = ride(RideStatus.ACCEPTEE).arrived(NOW);
        StoredRide started = onSite.started(NOW.plusSeconds(30));

        RideView onSiteView = RideView.of(onSite, null, driver);
        RideView startedView = RideView.of(started, null, driver);

        assertThat(onSiteView.passenger().phoneNumber()).isEqualTo(PHONE);
        assertThat(onSiteView.arrivedAt()).isEqualTo(NOW);
        assertThat(startedView.passenger().phoneNumber()).isNull();
        assertThat(startedView.passenger().displayName()).isEqualTo(NAME);
        assertThat(startedView.arrivedAt()).isEqualTo(NOW);
        assertThat(startedView.startedAt()).isEqualTo(NOW.plusSeconds(30));
    }

    // ---------------------------------------------------------------- masquage

    @Test
    void noToStringShowsThePosition() {
        PointBody point = new PointBody(0.4242, 0.7373);
        for (Object value : List.of(
                new RideTransitionRequest(point, NOW),
                new RideTransitionOrder(new GeoPoint(0.4242, 0.7373), NOW),
                RideRules.transition(new RideTransitionRequest(point, null)))) {
            assertThat(value.toString())
                    .as(value.getClass().getSimpleName())
                    .doesNotContain("0.4242")
                    .doesNotContain("0.7373");
        }
    }

    // ---------------------------------------------------------------- outils

    /** Course saisie par l'opérateur, attribuée au chauffeur {@link #DRIVER} sur {@link #VEHICLE}, au statut voulu. */
    private static StoredRide ride(RideStatus status) {
        StoredRide.Cancellation cancellation = status == RideStatus.ANNULEE
                ? new StoredRide.Cancellation(DRIVER, Role.DRIVER, "Motif fictif", RideStatus.ACCEPTEE, NOW)
                : null;
        return new StoredRide(
                UUID.randomUUID(), RideOrigin.OPERATEUR, status, 4L, 4L, DRIVER, VEHICLE, SHIFT,
                new Place(new GeoPoint(0.1, 0.2), null, null), new Place(new GeoPoint(0.3, 0.4), null, null),
                UUID.randomUUID(), 500L, 0L, 500L, PaymentMethod.CASH, customer(), UUID.randomUUID(), null, CREATED,
                ACCEPTED, null, status == RideStatus.EN_COURSE ? NOW : null, null, cancellation);
    }

    private static Customer customer() {
        return new Customer(PhoneNumber.of(PHONE), NAME, null);
    }

    private static void assertRefusedOn(PointBody position, String field) {
        assertThatThrownBy(() -> RideRules.transition(new RideTransitionRequest(position, null)))
                .isInstanceOfSatisfying(RideException.class, e -> {
                    assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                    assertThat(e.getMessage()).doesNotContain("91").doesNotContain("180.5");
                });
    }
}
