package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;
import sn.fidju.driver.OpenShift;
import sn.fidju.pricing.CurrentFare;
import sn.fidju.ride.HailedRideRequest.PlaceBody;
import sn.fidju.ride.HailedRideRequest.PointBody;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.ride.RideViews.VehicleSummary;
import sn.fidju.shared.GeoPoint;

/**
 * Règles de la course hélée sans base ni contexte Spring : contrôle du corps, heure du geste, prix figé à la création,
 * accès à une course et masquage des positions dans les {@code toString()}.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires, identifiants tirés au hasard.
 */
class RideRulesTests {

    private static final Instant NOW = Instant.parse("2026-10-31T09:00:00Z");
    private static final UUID DRIVER = UUID.randomUUID();
    private static final UUID VEHICLE = UUID.randomUUID();
    private static final UUID SHIFT = UUID.randomUUID();

    // ---------------------------------------------------------------- points

    @Test
    void aValidPointIsKept() {
        GeoPoint point = RideRules.point("pickup", new PointBody(-90.0, 180.0));
        assertThat(point.lat()).isEqualTo(-90.0);
        assertThat(point.lng()).isEqualTo(180.0);
    }

    @ParameterizedTest(name = "lat={0}, lng={1} → {2}")
    @CsvSource({
        ",0.2,pickup.lat",
        "0.1,,pickup.lng",
        "90.0001,0.2,pickup.lat",
        "-90.0001,0.2,pickup.lat",
        "NaN,0.2,pickup.lat",
        "Infinity,0.2,pickup.lat",
        "0.1,180.0001,pickup.lng",
        "0.1,-180.0001,pickup.lng",
        "0.1,NaN,pickup.lng",
        "0.1,-Infinity,pickup.lng"
    })
    void anInvalidPointIsRefusedOnItsField(Double lat, Double lng, String field) {
        assertThatThrownBy(() -> RideRules.point("pickup", new PointBody(lat, lng)))
                .isInstanceOfSatisfying(RideException.class, e -> {
                    assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                    // Le message ne recopie jamais la valeur reçue.
                    assertThat(e.getMessage()).doesNotContain("0001").doesNotContain("NaN");
                });
    }

    @Test
    void aMissingPickupIsRefused() {
        assertThatThrownBy(() -> RideRules.point("pickup", null))
                .isInstanceOfSatisfying(RideException.class, e -> assertThat(e.field()).isEqualTo("pickup"));
    }

    // ---------------------------------------------------------------- arrivée

    @Test
    void theDropoffIsOptional() {
        assertThat(RideRules.dropoff(null)).isNull();
    }

    @Test
    void aDropoffNeedsAPoint() {
        assertThatThrownBy(() -> RideRules.dropoff(new PlaceBody(null, "Repère fictif", null)))
                .isInstanceOfSatisfying(RideException.class, e -> assertThat(e.field()).isEqualTo("dropoff.point"));
        assertThatThrownBy(() -> RideRules.dropoff(new PlaceBody(new PointBody(91.0, 0.2), null, null)))
                .isInstanceOfSatisfying(
                        RideException.class, e -> assertThat(e.field()).isEqualTo("dropoff.point.lat"));
    }

    @Test
    void aLabelHasAtMost200Characters() {
        UUID landmark = UUID.randomUUID();
        Place place = RideRules.dropoff(new PlaceBody(new PointBody(0.5, 0.5), "é".repeat(200), landmark));
        assertThat(place.label()).hasSize(200);
        assertThat(place.landmarkId()).isEqualTo(landmark);

        assertThatThrownBy(() -> RideRules.dropoff(new PlaceBody(new PointBody(0.5, 0.5), "x".repeat(201), null)))
                .isInstanceOfSatisfying(RideException.class, e -> assertThat(e.field()).isEqualTo("dropoff.label"));
    }

    // ---------------------------------------------------------------- heure du geste

    @Test
    void aGestureTimeIsTruncatedToTheMillisecond() {
        assertThat(RideRules.truncated(Instant.parse("2026-10-31T08:59:59.123456789Z")))
                .isEqualTo(Instant.parse("2026-10-31T08:59:59.123Z"));
        assertThat(RideRules.truncated(null)).isNull();
    }

    @Test
    void aGestureTimeMayNotBeAfterTheServerTimeWithoutTolerance() {
        assertThatCode(() -> RideRules.requireNotInFuture(null, NOW)).doesNotThrowAnyException();
        assertThatCode(() -> RideRules.requireNotInFuture(NOW, NOW)).doesNotThrowAnyException();
        assertThatThrownBy(() -> RideRules.requireNotInFuture(NOW.plusMillis(1), NOW))
                .isInstanceOfSatisfying(RideException.class, e -> {
                    assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("occurredAt");
                });
    }

    @Test
    void aGestureTimeMayNotBeBeforeTheServerStartOfAnOnlineShift() {
        OpenShift shift = new OpenShift(SHIFT, DRIVER, VEHICLE, NOW, null);
        assertThatCode(() -> RideRules.requireNotBeforeShift(null, shift)).doesNotThrowAnyException();
        assertThatCode(() -> RideRules.requireNotBeforeShift(NOW, shift)).doesNotThrowAnyException();
        assertThatThrownBy(() -> RideRules.requireNotBeforeShift(NOW.minusMillis(1), shift))
                .isInstanceOfSatisfying(RideException.class, e -> assertThat(e.field()).isEqualTo("occurredAt"));
    }

    @Test
    void aQueuedShiftOpeningIsComparedOnTheDeviceClock() {
        Instant openedOnDevice = NOW.minusSeconds(3_600);
        OpenShift shift = new OpenShift(SHIFT, DRIVER, VEHICLE, NOW, openedOnDevice);
        assertThatCode(() -> RideRules.requireNotBeforeShift(openedOnDevice.plusSeconds(60), shift))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> RideRules.requireNotBeforeShift(openedOnDevice.minusMillis(1), shift))
                .isInstanceOf(RideException.class);
    }

    // ---------------------------------------------------------------- empreinte de la requête

    @Test
    void theFingerprintDistinguishesEveryField() {
        GeoPoint pickup = new GeoPoint(0.1, 0.2);
        Place dropoff = new Place(new GeoPoint(0.5, 0.5), "a|label=b", null);
        String base = RideRules.fingerprint(pickup, null, null);

        assertThat(RideRules.fingerprint(new GeoPoint(0.1, 0.2), null, null)).isEqualTo(base);
        assertThat(RideRules.fingerprint(new GeoPoint(0.1, 0.3), null, null)).isNotEqualTo(base);
        assertThat(RideRules.fingerprint(pickup, dropoff, null)).isNotEqualTo(base);
        assertThat(RideRules.fingerprint(pickup, null, NOW)).isNotEqualTo(base);
        assertThat(RideRules.fingerprint(pickup, new Place(new GeoPoint(0.5, 0.5), "a", null), null))
                .isNotEqualTo(RideRules.fingerprint(pickup, dropoff, null));
        assertThat(RideRules.fingerprint(pickup, new Place(new GeoPoint(0.5, 0.5), null, UUID.randomUUID()), null))
                .isNotEqualTo(RideRules.fingerprint(pickup, new Place(new GeoPoint(0.5, 0.5), null, null), null));
    }

    // ---------------------------------------------------------------- course hélée à la création

    @Test
    void aHailedRideStartsInProgressAtTheCurrentFare() {
        OpenShift shift = new OpenShift(SHIFT, DRIVER, VEHICLE, NOW.minusSeconds(600), null);
        CurrentFare fare = new CurrentFare(UUID.randomUUID(), 650L);
        UUID id = UUID.randomUUID();

        StoredRide ride = StoredRide.hailed(id, shift, new GeoPoint(0.1, 0.2), null, fare, NOW);

        assertThat(ride.id()).isEqualTo(id);
        assertThat(ride.origin()).isEqualTo(RideOrigin.HELEE);
        assertThat(ride.status()).isEqualTo(RideStatus.EN_COURSE);
        assertThat(ride.version()).isEqualTo(1L);
        assertThat(ride.revision()).isEqualTo(1L);
        assertThat(ride.driverId()).isEqualTo(DRIVER);
        assertThat(ride.vehicleId()).isEqualTo(VEHICLE);
        assertThat(ride.shiftId()).isEqualTo(SHIFT);
        assertThat(ride.fareId()).isEqualTo(fare.id());
        assertThat(ride.announcedPriceXof()).isEqualTo(650L);
        assertThat(ride.discountXof()).isZero();
        assertThat(ride.amountDueXof()).isEqualTo(650L);
        assertThat(ride.paymentMethod()).isEqualTo(PaymentMethod.CASH);
        assertThat(ride.createdAt()).isEqualTo(NOW);
        assertThat(ride.startedAt()).isEqualTo(NOW);
        assertThat(ride.dropoff()).isNull();
    }

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void onlyAcceptedArrivedAndInProgressRidesAreActive(RideStatus status) {
        boolean expected =
                status == RideStatus.ACCEPTEE || status == RideStatus.SUR_PLACE || status == RideStatus.EN_COURSE;
        assertThat(status.isActive()).isEqualTo(expected);
    }

    // ---------------------------------------------------------------- accès à une course

    @Test
    void theDriverReadsOnlyHisRides() {
        StoredRide ride = hailed();
        assertThat(new RideReader(DRIVER, Set.of(Role.DRIVER)).canRead(ride)).isTrue();
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.DRIVER)).canRead(ride)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT"})
    void theBackOfficeReadsEveryRide(Role role) {
        assertThat(new RideReader(UUID.randomUUID(), Set.of(role)).canRead(hailed())).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"PASSENGER", "ADMIN", "TABLET"})
    void noOtherRoleReadsAHailedRide(Role role) {
        // Le passager ne voit que ses courses ; une course hélée n'a pas de compte passager. ADMIN et TABLET sont déjà
        // refusés par la sécurité (x-roles de getRide).
        assertThat(new RideReader(DRIVER, Set.of(role)).canRead(hailed())).isFalse();
    }

    // ---------------------------------------------------------------- positions masquées

    @Test
    void noToStringRevealsACoordinateOrALabel() {
        GeoPoint pickup = new GeoPoint(0.4242424242, 0.7373737373);
        Place dropoff = new Place(new GeoPoint(0.5151515151, 0.6262626262), "Repère fictif", null);
        StoredRide ride = StoredRide.hailed(
                UUID.randomUUID(),
                new OpenShift(SHIFT, DRIVER, VEHICLE, NOW, null),
                pickup,
                dropoff,
                new CurrentFare(UUID.randomUUID(), 500L),
                NOW);
        RideView view = RideView.of(ride, new VehicleSummary(VEHICLE, "ZG-401", null));
        HailedRideRequest request = new HailedRideRequest(
                new PointBody(0.4242424242, 0.7373737373),
                new PlaceBody(new PointBody(0.5151515151, 0.6262626262), "Repère fictif", null),
                NOW);
        RideIdempotency.Call call = new RideIdempotency.Call(
                DRIVER, UUID.randomUUID(), "createHailedRide", RideRules.fingerprint(pickup, dropoff, NOW), 201, "/");

        for (Object value : new Object[] {
            ride, dropoff, view, view.pickup(), view.dropoff(), view.pickup().point(), request, request.pickup(),
            request.dropoff(), call
        }) {
            assertThat(value.toString())
                    .as(value.getClass().getSimpleName())
                    .doesNotContain("0.4242")
                    .doesNotContain("0.7373")
                    .doesNotContain("0.5151")
                    .doesNotContain("0.6262")
                    .doesNotContain("Repère fictif");
        }
        assertThat(ride.toString()).contains(ride.id().toString());
    }

    private static StoredRide hailed() {
        return StoredRide.hailed(
                UUID.randomUUID(),
                new OpenShift(SHIFT, DRIVER, VEHICLE, NOW, null),
                new GeoPoint(0.1, 0.2),
                null,
                new CurrentFare(UUID.randomUUID(), 500L),
                NOW);
    }
}
