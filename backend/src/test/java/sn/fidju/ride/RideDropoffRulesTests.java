package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.ride.HailedRideRequest.PlaceBody;
import sn.fidju.ride.HailedRideRequest.PointBody;
import sn.fidju.shared.GeoPoint;

/**
 * Règles de la destination d'une course hélée ({@code setRideDropoff}, L1-RID-03) sans base ni contexte Spring :
 * origine et statut admis, contrôle du corps {@code RideDropoffUpdate}, empreinte d'idempotence, et
 * {@link StoredRide#withDropoff} (prix annoncé, statut et version inchangés, révision avancée).
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires, identifiants tirés au hasard.
 */
class RideDropoffRulesTests {

    private static final Instant CREATED = Instant.parse("2026-11-07T08:00:00Z");
    private static final UUID DRIVER = UUID.randomUUID();
    private static final UUID VEHICLE = UUID.randomUUID();
    private static final UUID SHIFT = UUID.randomUUID();
    private static final Place FIRST = new Place(new GeoPoint(0.3, 0.4), "Premier lieu fictif", null);
    private static final Place SECOND = new Place(new GeoPoint(0.5, 0.6), "Second lieu fictif", UUID.randomUUID());

    // ---------------------------------------------------------------- origine et statut admis

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void aHailedRideIsEditableOnlyWhileInProgress(RideStatus status) {
        assertThat(RideRules.mayEditDropoff(ride(RideOrigin.HELEE, status, null)))
                .as(status.name())
                .isEqualTo(status == RideStatus.EN_COURSE);
    }

    @ParameterizedTest
    @EnumSource(value = RideOrigin.class, names = "HELEE", mode = EnumSource.Mode.EXCLUDE)
    void aRideOfAnotherOriginIsNeverEditable(RideOrigin origin) {
        for (RideStatus status : RideStatus.values()) {
            assertThat(RideRules.mayEditDropoff(ride(origin, status, FIRST))).as(origin + " " + status).isFalse();
        }
    }

    // ---------------------------------------------------------------- StoredRide.withDropoff

    @Test
    void settingTheDropoffAdvancesOnlyTheRevision() {
        StoredRide before = ride(RideOrigin.HELEE, RideStatus.EN_COURSE, null);

        StoredRide after = before.withDropoff(FIRST);

        assertThat(after.dropoff()).isEqualTo(FIRST);
        assertThat(after.revision()).isEqualTo(before.revision() + 1);
        assertThat(after.version()).isEqualTo(before.version());
        assertThat(after.status()).isEqualTo(RideStatus.EN_COURSE);
        assertThat(after.announcedPriceXof()).isEqualTo(before.announcedPriceXof());
        assertThat(after.discountXof()).isEqualTo(before.discountXof());
        assertThat(after.amountDueXof()).isEqualTo(before.amountDueXof());
        assertThat(after.pickup()).isEqualTo(before.pickup());
        assertThat(after.driverId()).isEqualTo(DRIVER);
        assertThat(after.startedAt()).isEqualTo(before.startedAt());
    }

    @Test
    void theDropoffCanBeReplacedAsOftenAsNeeded() {
        StoredRide twice = ride(RideOrigin.HELEE, RideStatus.EN_COURSE, FIRST).withDropoff(SECOND).withDropoff(FIRST);

        assertThat(twice.dropoff()).isEqualTo(FIRST);
        assertThat(twice.revision()).isEqualTo(7L);
        assertThat(twice.version()).isEqualTo(4L);
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = "EN_COURSE", mode = EnumSource.Mode.EXCLUDE)
    void theDropoffOfAHailedRideOutsideInProgressCannotBeWritten(RideStatus status) {
        assertThatThrownBy(() -> ride(RideOrigin.HELEE, status, null).withDropoff(FIRST))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theDropoffOfAnotherOriginCannotBeWritten() {
        assertThatThrownBy(() -> ride(RideOrigin.OPERATEUR, RideStatus.EN_COURSE, FIRST).withDropoff(SECOND))
                .isInstanceOf(IllegalStateException.class);
    }

    // ---------------------------------------------------------------- corps RideDropoffUpdate

    @Test
    void aValidBodyBecomesAnOrder() {
        Instant occurredAt = Instant.parse("2026-11-07T08:24:59.123456Z");
        RideDropoffRequest request = new RideDropoffRequest(place(0.3, 0.4, "Lieu fictif"), occurredAt);

        RideDropoffOrder order = RideRules.dropoffUpdate(request);

        assertThat(order.dropoff().point()).isEqualTo(new GeoPoint(0.3, 0.4));
        assertThat(order.dropoff().label()).isEqualTo("Lieu fictif");
        assertThat(order.occurredAt()).isEqualTo(Instant.parse("2026-11-07T08:24:59.123Z"));
    }

    @Test
    void theDeviceTimeIsOptional() {
        assertThat(RideRules.dropoffUpdate(new RideDropoffRequest(place(0.3, 0.4, null), null)).occurredAt())
                .isNull();
    }

    @Test
    void anAbsentBodyOrDropoffIsRefused() {
        assertRefusedOn(null, "dropoff");
        assertRefusedOn(new RideDropoffRequest(null, null), "dropoff");
    }

    @Test
    void anInvalidPointOrLabelIsRefusedOnItsField() {
        assertRefusedOn(new RideDropoffRequest(new PlaceBody(null, "x", null), null), "dropoff.point");
        assertRefusedOn(new RideDropoffRequest(place(91.0, 0.2, null), null), "dropoff.point.lat");
        assertRefusedOn(new RideDropoffRequest(place(0.1, -180.5, null), null), "dropoff.point.lng");
        assertRefusedOn(new RideDropoffRequest(place(0.1, 0.2, "x".repeat(201)), null), "dropoff.label");
    }

    @Test
    void theBodyShowsNoPlaceInItsTextForms() {
        RideDropoffRequest request = new RideDropoffRequest(place(0.4646464646, 0.5757575757, "Lieu Secret"), null);
        RideDropoffOrder order = RideRules.dropoffUpdate(request);

        assertThat(request.toString()).doesNotContain("0.4646").doesNotContain("Lieu Secret");
        assertThat(order.toString()).doesNotContain("0.4646").doesNotContain("Lieu Secret");
    }

    // ---------------------------------------------------------------- empreinte d'idempotence

    @Test
    void theFingerprintCoversTheRideTheTabletThePlaceAndTheDeviceTime() {
        UUID rideId = UUID.randomUUID();
        UUID tablet = UUID.randomUUID();
        Instant at = Instant.parse("2026-11-07T08:00:00Z");
        RideDropoffOrder order = new RideDropoffOrder(FIRST, at);
        String base = RideRules.fingerprint(rideId, tablet, order);

        assertThat(RideRules.fingerprint(rideId, tablet, new RideDropoffOrder(FIRST, at))).isEqualTo(base);
        assertThat(RideRules.fingerprint(UUID.randomUUID(), tablet, order)).isNotEqualTo(base);
        assertThat(RideRules.fingerprint(rideId, UUID.randomUUID(), order)).isNotEqualTo(base);
        assertThat(RideRules.fingerprint(rideId, null, order)).isNotEqualTo(base);
        assertThat(RideRules.fingerprint(rideId, tablet, new RideDropoffOrder(SECOND, at))).isNotEqualTo(base);
        assertThat(RideRules.fingerprint(rideId, tablet, new RideDropoffOrder(FIRST, null))).isNotEqualTo(base);
        assertThat(RideRules.fingerprint(
                        rideId,
                        tablet,
                        new RideDropoffOrder(new Place(FIRST.point(), "Autre libellé", null), at)))
                .isNotEqualTo(base);
    }

    // ---------------------------------------------------------------- outils

    private static PlaceBody place(double lat, double lng, String label) {
        return new PlaceBody(new PointBody(lat, lng), label, null);
    }

    private static void assertRefusedOn(RideDropoffRequest request, String field) {
        assertThatThrownBy(() -> RideRules.dropoffUpdate(request))
                .isInstanceOfSatisfying(RideException.class, e -> {
                    assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                    assertThat(e.getMessage()).doesNotContain("91").doesNotContain("180.5");
                });
    }

    /** Course de version 4 et de révision 5, prix annoncé 500 sans réduction, en espèces. */
    private static StoredRide ride(RideOrigin origin, RideStatus status, Place dropoff) {
        StoredRide.Cancellation cancellation = status == RideStatus.ANNULEE
                ? new StoredRide.Cancellation(DRIVER, sn.fidju.account.Role.DRIVER, "Motif fictif", RideStatus.ACCEPTEE,
                        CREATED)
                : null;
        return new StoredRide(
                UUID.randomUUID(), origin, status, 4L, 5L, DRIVER, VEHICLE, SHIFT,
                new Place(new GeoPoint(0.1, 0.2), null, null), dropoff, UUID.randomUUID(), 500L, 0L, 500L,
                PaymentMethod.CASH, null, null, null, CREATED, null, null, CREATED, null, cancellation, null);
    }
}
