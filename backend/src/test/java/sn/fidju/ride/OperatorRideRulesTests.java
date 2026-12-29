package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.account.Role;
import sn.fidju.pricing.EstimateCheck;
import sn.fidju.ride.HailedRideRequest.PlaceBody;
import sn.fidju.ride.HailedRideRequest.PointBody;
import sn.fidju.ride.RideViews.PassengerSummary;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.Language;

/**
 * Règles de la course saisie par l'opérateur et de la liste des courses, sans base ni contexte Spring : contrôle du
 * corps {@code OperatorRideCreate}, empreinte d'idempotence, reprise de l'estimation, transition, curseur, taille de
 * page, minimisation du numéro du client et masquage des données dans les {@code toString()}.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires, numéros de test ({@code +22170000000x}), nom
 * inventé, identifiants tirés au hasard.
 */
class OperatorRideRulesTests {

    private static final Instant NOW = Instant.parse("2026-10-31T09:00:00Z");
    private static final UUID ESTIMATE = UUID.randomUUID();
    private static final String PHONE = "+221700000006";
    private static final String NAME = "Client Fictif Unitaire";
    private static final String NOTE = "Indication fictive unitaire";

    // ---------------------------------------------------------------- corps OperatorRideCreate

    @Test
    void aCompleteBodyIsKept() {
        UUID landmark = UUID.randomUUID();
        OperatorRideOrder order = RideRules.operatorOrder(new OperatorRideRequest(
                ESTIMATE,
                PHONE,
                NAME,
                "wo",
                new PlaceBody(new PointBody(0.1, 0.2), "Départ fictif", landmark),
                new PlaceBody(new PointBody(0.3, 0.4), null, null),
                "WAVE",
                NOTE));

        assertThat(order.priceEstimateId()).isEqualTo(ESTIMATE);
        assertThat(order.customer().phone().value()).isEqualTo(PHONE);
        assertThat(order.customer().name()).isEqualTo(NAME);
        assertThat(order.customer().language()).isEqualTo(Language.WO);
        assertThat(order.pickup().point()).isEqualTo(new GeoPoint(0.1, 0.2));
        assertThat(order.pickup().label()).isEqualTo("Départ fictif");
        assertThat(order.pickup().landmarkId()).isEqualTo(landmark);
        assertThat(order.dropoff().point()).isEqualTo(new GeoPoint(0.3, 0.4));
        assertThat(order.paymentMethod()).isEqualTo(PaymentMethod.WAVE);
        assertThat(order.note()).isEqualTo(NOTE);
    }

    @Test
    void optionalFieldsMayBeAbsentAndCashIsTheDefaultPaymentMethod() {
        OperatorRideOrder order = RideRules.operatorOrder(minimal(PHONE));

        assertThat(order.customer().name()).isNull();
        assertThat(order.customer().language()).isNull();
        assertThat(order.paymentMethod()).isEqualTo(PaymentMethod.CASH);
        assertThat(order.note()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "+221", "+22170000000", "+2217000000061", "221700000006", "+33612345678", "+22170000000a"})
    void aCustomerPhoneOutsideTheContractFormatIsRefused(String phone) {
        assertRefusedOn(minimal(phone), "customerPhone");
    }

    @Test
    void eachMissingOrInvalidFieldIsNamed() {
        PlaceBody place = new PlaceBody(new PointBody(0.1, 0.2), null, null);
        assertRefusedOn(new OperatorRideRequest(null, PHONE, null, null, place, place, null, null), "priceEstimateId");
        assertRefusedOn(new OperatorRideRequest(ESTIMATE, null, null, null, place, place, null, null), "customerPhone");
        assertRefusedOn(new OperatorRideRequest(ESTIMATE, PHONE, null, "FR", place, place, null, null),
                "customerLanguage");
        assertRefusedOn(new OperatorRideRequest(ESTIMATE, PHONE, null, null, null, place, null, null), "pickup");
        assertRefusedOn(new OperatorRideRequest(ESTIMATE, PHONE, null, null, place, null, null, null), "dropoff");
        assertRefusedOn(
                new OperatorRideRequest(
                        ESTIMATE, PHONE, null, null, place, new PlaceBody(null, null, null), null, null),
                "dropoff.point");
        assertRefusedOn(new OperatorRideRequest(ESTIMATE, PHONE, null, null, place, place, "cash", null),
                "paymentMethod");
        assertRefusedOn(new OperatorRideRequest(ESTIMATE, PHONE, "é".repeat(101), null, place, place, null, null),
                "customerName");
        assertRefusedOn(new OperatorRideRequest(ESTIMATE, PHONE, null, null, place, place, null, "x".repeat(501)),
                "note");
        assertRefusedOn(
                new OperatorRideRequest(
                        ESTIMATE, PHONE, null, null, new PlaceBody(new PointBody(0.1, 0.2), "l".repeat(201), null),
                        place, null, null),
                "pickup.label");
        assertThatThrownBy(() -> RideRules.operatorOrder(null)).isInstanceOf(RideException.class);
    }

    @Test
    void textsAtTheirMaximumLengthAreAccepted() {
        PlaceBody place = new PlaceBody(new PointBody(0.1, 0.2), "é".repeat(200), null);
        OperatorRideOrder order = RideRules.operatorOrder(new OperatorRideRequest(
                ESTIMATE, PHONE, "é".repeat(100), "fr", place, place, "ORANGE_MONEY", "x".repeat(500)));
        assertThat(order.customer().name()).hasSize(100);
        assertThat(order.note()).hasSize(500);
        assertThat(order.paymentMethod()).isEqualTo(PaymentMethod.ORANGE_MONEY);
    }

    // ---------------------------------------------------------------- empreinte de la requête

    @Test
    void theFingerprintDistinguishesEveryFieldAndKeepsTheDefaultPaymentMethod() {
        OperatorRideOrder base = RideRules.operatorOrder(full(null));
        String fingerprint = RideRules.fingerprint(base);

        assertThat(RideRules.fingerprint(RideRules.operatorOrder(full(null)))).isEqualTo(fingerprint);
        // Mode absent ou CASH explicite : la même requête.
        assertThat(RideRules.fingerprint(RideRules.operatorOrder(full("CASH")))).isEqualTo(fingerprint);
        assertThat(RideRules.fingerprint(RideRules.operatorOrder(full("WAVE")))).isNotEqualTo(fingerprint);
        PlaceBody place = new PlaceBody(new PointBody(0.1, 0.2), null, null);
        for (OperatorRideRequest other : new OperatorRideRequest[] {
            new OperatorRideRequest(UUID.randomUUID(), PHONE, NAME, "wo", place, place, null, NOTE),
            new OperatorRideRequest(ESTIMATE, "+221700000007", NAME, "wo", place, place, null, NOTE),
            new OperatorRideRequest(ESTIMATE, PHONE, "Autre", "wo", place, place, null, NOTE),
            new OperatorRideRequest(ESTIMATE, PHONE, NAME, "fr", place, place, null, NOTE),
            new OperatorRideRequest(ESTIMATE, PHONE, NAME, null, place, place, null, NOTE),
            new OperatorRideRequest(ESTIMATE, PHONE, NAME, "wo", place, place, null, null),
            new OperatorRideRequest(
                    ESTIMATE, PHONE, NAME, "wo", new PlaceBody(new PointBody(0.1, 0.3), null, null), place, null, NOTE),
            new OperatorRideRequest(
                    ESTIMATE, PHONE, NAME, "wo", place, new PlaceBody(new PointBody(0.1, 0.2), "a", null), null, NOTE),
            new OperatorRideRequest(
                    ESTIMATE, PHONE, NAME, "wo", place, new PlaceBody(new PointBody(0.1, 0.2), null, ESTIMATE), null,
                    NOTE),
        }) {
            assertThat(RideRules.fingerprint(RideRules.operatorOrder(other))).isNotEqualTo(fingerprint);
        }
    }

    // ---------------------------------------------------------------- course à sa création

    @Test
    void anOperatorRideTakesItsAmountsFromTheEstimateThenMovesToSearching() {
        OperatorRideOrder order = RideRules.operatorOrder(full("WAVE"));
        UUID fare = UUID.randomUUID();
        EstimateCheck.Valid estimate = new EstimateCheck.Valid(
                ESTIMATE, fare, 650L, 150L, 500L, new GeoPoint(0.1, 0.2), new GeoPoint(0.1, 0.2));
        UUID id = UUID.randomUUID();

        StoredRide requested = StoredRide.requestedByOperator(id, order, estimate, NOW, null);

        assertThat(requested.id()).isEqualTo(id);
        assertThat(requested.origin()).isEqualTo(RideOrigin.OPERATEUR);
        assertThat(requested.status()).isEqualTo(RideStatus.DEMANDEE);
        assertThat(requested.version()).isEqualTo(1L);
        assertThat(requested.revision()).isEqualTo(1L);
        assertThat(requested.driverId()).isNull();
        assertThat(requested.vehicleId()).isNull();
        assertThat(requested.shiftId()).isNull();
        assertThat(requested.fareId()).isEqualTo(fare);
        assertThat(requested.announcedPriceXof()).isEqualTo(650L);
        assertThat(requested.discountXof()).isEqualTo(150L);
        assertThat(requested.amountDueXof()).isEqualTo(500L);
        assertThat(requested.paymentMethod()).isEqualTo(PaymentMethod.WAVE);
        assertThat(requested.customer()).isEqualTo(order.customer());
        assertThat(requested.priceEstimateId()).isEqualTo(ESTIMATE);
        assertThat(requested.driverNote()).isEqualTo(NOTE);
        assertThat(requested.createdAt()).isEqualTo(NOW);
        assertThat(requested.startedAt()).isNull();

        StoredRide searching = requested.movedTo(RideStatus.RECHERCHE);
        assertThat(searching.status()).isEqualTo(RideStatus.RECHERCHE);
        assertThat(searching.version()).isEqualTo(2L);
        assertThat(searching.revision()).isEqualTo(2L);
        assertThat(searching).usingRecursiveComparison()
                .ignoringFields("status", "version", "revision")
                .isEqualTo(requested);
    }

    // ---------------------------------------------------------------- minimisation du numéro du client

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void theDriverSeesTheCustomerPhoneOnlyWhenAcceptedOrArrived(RideStatus status) {
        // ADR 0019 : de ACCEPTEE à SUR_PLACE seulement, plus en EN_COURSE ni en TERMINEE.
        boolean expected = status == RideStatus.ACCEPTEE || status == RideStatus.SUR_PLACE;
        assertThat(RideRules.driverSeesCustomerPhone(status)).isEqualTo(expected);

        // Une course annulée passe par cancelled(), qui exige un motif, et une course payée par paid(), après
        // TERMINEE, avec le paiement réussi (StoredRide.movedTo refuse ANNULEE et PAYEE).
        StoredRide shown = switch (status) {
            case DEMANDEE -> operatorRide();
            case ANNULEE -> operatorRide().cancelled(UUID.randomUUID(), Role.OPERATOR, "Client injoignable", NOW);
            case PAYEE -> operatorRide().movedTo(RideStatus.TERMINEE).paid(UUID.randomUUID(), 500L, NOW);
            default -> operatorRide().movedTo(status);
        };
        PassengerSummary driverView = PassengerSummary.of(shown, new RideReader(UUID.randomUUID(), Set.of(Role.DRIVER)));
        assertThat(driverView.phoneNumber()).isEqualTo(expected ? PHONE : null);
        assertThat(driverView.displayName()).isEqualTo(NAME);
        assertThat(driverView.id()).isNull();

        PassengerSummary backOffice =
                PassengerSummary.of(shown, new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR)));
        assertThat(backOffice.phoneNumber()).isEqualTo(PHONE);
    }

    @Test
    void aRideWithoutCustomerHasNoPassengerSummary() {
        StoredRide hailed = StoredRide.hailed(
                UUID.randomUUID(),
                new sn.fidju.driver.OpenShift(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), NOW, null),
                new GeoPoint(0.1, 0.2),
                null,
                new sn.fidju.pricing.CurrentFare(UUID.randomUUID(), 500L),
                NOW);
        assertThat(PassengerSummary.of(hailed, new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR)))).isNull();
    }

    @Test
    void readerScopes() {
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.SUPPORT)).isBackOffice()).isTrue();
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.SUPPORT)).isSupport()).isTrue();
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR)).isSupport()).isFalse();
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.DRIVER)).isDriverOnly()).isTrue();
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.DRIVER, Role.OPERATOR)).isDriverOnly()).isFalse();
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.PASSENGER)).isDriverOnly()).isFalse();
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.PASSENGER)).isBackOffice()).isFalse();
        // Une course saisie par l'opérateur n'a pas de compte passager : invisible du rôle PASSENGER.
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.PASSENGER)).canRead(operatorRide())).isFalse();
    }

    // ---------------------------------------------------------------- curseur et taille de page

    @Test
    void aCursorRoundTrips() {
        UUID id = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-10-30T10:15:30.123Z");
        String cursor = RideCursor.of(createdAt, id);

        assertThat(RideCursor.read(cursor)).isEqualTo(new RideCursor.Key(createdAt, id));
        assertThat(RideCursor.read(null)).isNull();
        assertThat(RideCursor.read("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"pas-un-curseur", "@@@", "ZjE6YWJj"})
    void anUnreadableCursorIsRefused(String cursor) {
        assertRefusedOn(() -> RideCursor.read(cursor), "cursor");
    }

    @Test
    void aCursorOfAnotherListOrTooLongIsRefused() {
        UUID id = UUID.randomUUID();
        String fareCursor = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("f1:" + id + ":2026-10-30T10:15:30Z").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertRefusedOn(() -> RideCursor.read(fareCursor), "cursor");
        String badInstant = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("r1:" + id + ":hier").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertRefusedOn(() -> RideCursor.read(badInstant), "cursor");
        assertRefusedOn(() -> RideCursor.read("a".repeat(RideCursor.MAX_LENGTH + 1)), "cursor");
    }

    @Test
    void thePageLimitFollowsTheContract() {
        assertThat(RideRules.pageLimit(null)).isEqualTo(20);
        assertThat(RideRules.pageLimit(1)).isEqualTo(1);
        assertThat(RideRules.pageLimit(100)).isEqualTo(100);
        assertRefusedOn(() -> RideRules.pageLimit(0), "limit");
        assertRefusedOn(() -> RideRules.pageLimit(101), "limit");
        assertThat(RideRules.customerPhoneFilter(null)).isNull();
        assertThat(RideRules.customerPhoneFilter(PHONE).value()).isEqualTo(PHONE);
        assertRefusedOn(() -> RideRules.customerPhoneFilter("770000006"), "customerPhone");
    }

    // ---------------------------------------------------------------- données masquées

    @Test
    void noToStringRevealsACoordinateALabelOrTheCustomer() {
        OperatorRideRequest request = new OperatorRideRequest(
                ESTIMATE,
                PHONE,
                NAME,
                "wo",
                new PlaceBody(new PointBody(0.4242424242, 0.7373737373), "Repère fictif", null),
                new PlaceBody(new PointBody(0.5151515151, 0.6262626262), "Repère fictif", null),
                null,
                NOTE);
        OperatorRideOrder order = RideRules.operatorOrder(request);
        StoredRide ride = StoredRide.requestedByOperator(
                UUID.randomUUID(),
                order,
                new EstimateCheck.Valid(
                        ESTIMATE, UUID.randomUUID(), 500L, 0L, 500L, new GeoPoint(0.1, 0.2), new GeoPoint(0.1, 0.2)),
                NOW, null);
        RideView view = RideView.of(ride, null, new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR)));
        RideFilter filter = new RideFilter(
                Set.of(), null, null, null, null, RideRules.customerPhoneFilter(PHONE), null, null);
        RideIdempotency.Call call = new RideIdempotency.Call(
                UUID.randomUUID(), UUID.randomUUID(), "createOperatorRide", RideRules.fingerprint(order), 201, "/");

        for (Object value : new Object[] {request, order, order.customer(), ride, view, view.passenger(), filter, call}) {
            assertThat(value.toString())
                    .as(value.getClass().getSimpleName())
                    .doesNotContain("0.4242")
                    .doesNotContain("0.7373")
                    .doesNotContain("0.5151")
                    .doesNotContain("0.6262")
                    .doesNotContain("Repère fictif")
                    .doesNotContain(PHONE)
                    .doesNotContain("700000006")
                    .doesNotContain(NAME)
                    .doesNotContain(NOTE);
        }
    }

    // ---------------------------------------------------------------- outils

    private static OperatorRideRequest minimal(String phone) {
        PlaceBody place = new PlaceBody(new PointBody(0.1, 0.2), null, null);
        return new OperatorRideRequest(ESTIMATE, phone, null, null, place, place, null, null);
    }

    private static OperatorRideRequest full(String paymentMethod) {
        PlaceBody place = new PlaceBody(new PointBody(0.1, 0.2), null, null);
        return new OperatorRideRequest(ESTIMATE, PHONE, NAME, "wo", place, place, paymentMethod, NOTE);
    }

    private static StoredRide operatorRide() {
        return StoredRide.requestedByOperator(
                UUID.randomUUID(),
                RideRules.operatorOrder(full(null)),
                new EstimateCheck.Valid(
                        ESTIMATE, UUID.randomUUID(), 500L, 0L, 500L, new GeoPoint(0.1, 0.2), new GeoPoint(0.1, 0.2)),
                NOW, null);
    }

    private static void assertRefusedOn(OperatorRideRequest request, String field) {
        assertRefusedOn(() -> RideRules.operatorOrder(request), field);
    }

    private static void assertRefusedOn(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String field) {
        assertThatThrownBy(call).isInstanceOfSatisfying(RideException.class, e -> {
            assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
            assertThat(e.field()).isEqualTo(field);
            assertThat(e.getMessage()).doesNotContain(PHONE).doesNotContain(NAME);
        });
    }
}
