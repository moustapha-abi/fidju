package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sn.fidju.account.Role;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.ride.RideStatus;
import sn.fidju.safety.SafetyAlertBody.PointBody;
import sn.fidju.shared.GeoPoint;

/**
 * Règles de {@code triggerSafetyAlert} sans base : contrôle du corps, appartenance de l'appelant à la course, empreinte
 * de l'idempotence, {@code toString} sans donnée personnelle. Identifiants, coordonnées et heures fictifs.
 */
class SafetyRulesTests {

    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-00000000a001");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000a002");
    private static final UUID PASSENGER = UUID.fromString("0190d0a0-0000-7000-8000-00000000a003");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000a004");
    private static final UUID OTHER_VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000a005");
    private static final UUID STRANGER = UUID.fromString("0190d0a0-0000-7000-8000-00000000a006");

    private static final double LAT = 0.4848484;
    private static final double LNG = 0.5959595;

    // ---------------------------------------------------------------- corps

    @Test
    void aBodyWithOnlyTheRideIsValid() {
        SafetyAlertOrder order = SafetyRules.order(new SafetyAlertBody(RIDE, null, null));

        assertThat(order.rideId()).isEqualTo(RIDE);
        assertThat(order.position()).isNull();
        assertThat(order.occurredAt()).isNull();
    }

    @Test
    void thePositionAndTheTimeOfTheGestureAreKept() {
        SafetyAlertOrder order = SafetyRules.order(new SafetyAlertBody(
                RIDE, new PointBody(LAT, LNG), Instant.parse("2026-11-12T08:00:00.123456Z")));

        assertThat(order.position()).isEqualTo(new GeoPoint(LAT, LNG));
        // Information seulement : tronquée à la milliseconde, comme les autres heures d'appareil.
        assertThat(order.occurredAt()).isEqualTo(Instant.parse("2026-11-12T08:00:00.123Z"));
    }

    @Test
    void theRideIsRequired() {
        assertThatThrownBy(() -> SafetyRules.order(new SafetyAlertBody(null, null, null)))
                .isInstanceOfSatisfying(SafetyException.class, e -> {
                    assertThat(e.code()).isEqualTo(SafetyErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("rideId");
                });
    }

    @Test
    void aPositionIsCompleteAndWithinItsBoundsWhenSent() {
        assertRejected(new PointBody(null, LNG), "position.lat");
        assertRejected(new PointBody(LAT, null), "position.lng");
        assertRejected(new PointBody(90.5, LNG), "position.lat");
        assertRejected(new PointBody(-90.5, LNG), "position.lat");
        assertRejected(new PointBody(LAT, 180.5), "position.lng");
        assertRejected(new PointBody(LAT, -180.5), "position.lng");
        assertRejected(new PointBody(Double.NaN, LNG), "position.lat");
        assertRejected(new PointBody(LAT, Double.POSITIVE_INFINITY), "position.lng");
    }

    @Test
    void thePositionBoundsThemselvesAreAccepted() {
        assertThat(SafetyRules.order(new SafetyAlertBody(RIDE, new PointBody(90.0, 180.0), null)).position())
                .isEqualTo(new GeoPoint(90.0, 180.0));
        assertThat(SafetyRules.order(new SafetyAlertBody(RIDE, new PointBody(-90.0, -180.0), null)).position())
                .isEqualTo(new GeoPoint(-90.0, -180.0));
    }

    @Test
    void aRefusedPositionIsNotCopiedInTheMessage() {
        assertThatThrownBy(() -> SafetyRules.order(new SafetyAlertBody(RIDE, new PointBody(95.123456, LNG), null)))
                .isInstanceOfSatisfying(SafetyException.class,
                        e -> assertThat(e.getMessage()).doesNotContain("95.123456"));
    }

    private static void assertRejected(PointBody point, String field) {
        assertThatThrownBy(() -> SafetyRules.order(new SafetyAlertBody(RIDE, point, null)))
                .as(field)
                .isInstanceOfSatisfying(SafetyException.class, e -> {
                    assertThat(e.code()).isEqualTo(SafetyErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                });
    }

    // ---------------------------------------------------------------- appartenance à la course

    @Test
    void theAssignedDriverOnTheTabletOfTheRideVehicleRaisesAsDriver() {
        SafetyCaller driver = new SafetyCaller(DRIVER, Set.of(Role.DRIVER), VEHICLE);

        assertThat(SafetyRules.raisingRole(driver, ride(RideStatus.EN_COURSE, PASSENGER))).contains(Role.DRIVER);
        assertThat(SafetyRules.raisingRole(driver, ride(RideStatus.EN_COURSE, null))).contains(Role.DRIVER);
    }

    @Test
    void aDriverOnTheTabletOfAnotherVehicleOrOnAFreeTabletIsNotTheDriverOfTheRide() {
        assertThat(SafetyRules.raisingRole(
                        new SafetyCaller(DRIVER, Set.of(Role.DRIVER), OTHER_VEHICLE), ride(RideStatus.EN_COURSE, null)))
                .isEmpty();
        assertThat(SafetyRules.raisingRole(
                        new SafetyCaller(DRIVER, Set.of(Role.DRIVER), null), ride(RideStatus.EN_COURSE, null)))
                .isEmpty();
    }

    @Test
    void anotherDriverIsNotTheDriverOfTheRide() {
        assertThat(SafetyRules.raisingRole(
                        new SafetyCaller(STRANGER, Set.of(Role.DRIVER), VEHICLE), ride(RideStatus.EN_COURSE, null)))
                .isEmpty();
    }

    @Test
    void thePassengerOfTheRideRaisesAsPassenger() {
        assertThat(SafetyRules.raisingRole(
                        new SafetyCaller(PASSENGER, Set.of(Role.PASSENGER), null), ride(RideStatus.ACCEPTEE, PASSENGER)))
                .contains(Role.PASSENGER);
    }

    @Test
    void anotherPassengerIsNotThePassengerOfTheRide() {
        assertThat(SafetyRules.raisingRole(
                        new SafetyCaller(STRANGER, Set.of(Role.PASSENGER), null), ride(RideStatus.ACCEPTEE, PASSENGER)))
                .isEmpty();
    }

    /** Une course sans compte passager (hélée, saisie par l'opérateur) n'a aucun passager qui puisse la déclencher. */
    @Test
    void noPassengerOwnsARideWithoutPassengerAccount() {
        assertThat(SafetyRules.raisingRole(
                        new SafetyCaller(PASSENGER, Set.of(Role.PASSENGER), null), ride(RideStatus.EN_COURSE, null)))
                .isEmpty();
    }

    /** Le rôle compte autant que le compte : un passager ne se fait pas passer pour le chauffeur, et inversement. */
    @Test
    void theRoleOfTheTokenDecidesWhichPersonTheCallerIs() {
        assertThat(SafetyRules.raisingRole(
                        new SafetyCaller(DRIVER, Set.of(Role.PASSENGER), VEHICLE), ride(RideStatus.EN_COURSE, PASSENGER)))
                .isEmpty();
        assertThat(SafetyRules.raisingRole(
                        new SafetyCaller(PASSENGER, Set.of(Role.DRIVER), null), ride(RideStatus.EN_COURSE, PASSENGER)))
                .isEmpty();
        // Les rôles du back-office ne sont ni le chauffeur ni le passager d'une course.
        assertThat(SafetyRules.raisingRole(
                        new SafetyCaller(DRIVER, Set.of(Role.OPERATOR, Role.SUPPORT), VEHICLE),
                        ride(RideStatus.EN_COURSE, PASSENGER)))
                .isEmpty();
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void theFingerprintCoversTheRideThePositionAndTheTimeOfTheGesture() {
        SafetyAlertOrder base = new SafetyAlertOrder(RIDE, new GeoPoint(LAT, LNG), Instant.parse("2026-11-12T08:00:00Z"));

        String fingerprint = SafetyRules.fingerprint(base);

        assertThat(fingerprint).isEqualTo(SafetyRules.fingerprint(
                new SafetyAlertOrder(RIDE, new GeoPoint(LAT, LNG), Instant.parse("2026-11-12T08:00:00Z"))));
        assertThat(fingerprint)
                .isNotEqualTo(SafetyRules.fingerprint(
                        new SafetyAlertOrder(UUID.randomUUID(), base.position(), base.occurredAt())))
                .isNotEqualTo(SafetyRules.fingerprint(
                        new SafetyAlertOrder(RIDE, new GeoPoint(LAT, LNG + 0.0001), base.occurredAt())))
                .isNotEqualTo(SafetyRules.fingerprint(new SafetyAlertOrder(RIDE, null, base.occurredAt())))
                .isNotEqualTo(SafetyRules.fingerprint(
                        new SafetyAlertOrder(RIDE, base.position(), Instant.parse("2026-11-12T08:00:01Z"))))
                .isNotEqualTo(SafetyRules.fingerprint(new SafetyAlertOrder(RIDE, base.position(), null)));
    }

    // ---------------------------------------------------------------- données personnelles

    @Test
    void noPositionNorAccountInToString() {
        String rendered = String.join(
                " ",
                new SafetyAlertBody(RIDE, new PointBody(LAT, LNG), null).toString(),
                new SafetyAlertBody(RIDE, new PointBody(LAT, LNG), null).position().toString(),
                new SafetyAlertOrder(RIDE, new GeoPoint(LAT, LNG), null).toString(),
                new SafetyCaller(DRIVER, Set.of(Role.DRIVER), VEHICLE).toString(),
                new SafetyIdempotency.Call(DRIVER, UUID.randomUUID(), "triggerSafetyAlert",
                        SafetyRules.fingerprint(new SafetyAlertOrder(RIDE, new GeoPoint(LAT, LNG), null)), 201,
                        "/api/v1/safety/alerts").toString());

        assertThat(rendered).doesNotContain("4848484", "5959595");
        assertThat(rendered).contains(RIDE.toString());
    }

    private static RideParties ride(RideStatus status, UUID passenger) {
        return new RideParties(RIDE, status, passenger, DRIVER, VEHICLE, UUID.randomUUID());
    }
}
