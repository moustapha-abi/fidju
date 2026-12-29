package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.account.Role;
import sn.fidju.pricing.EstimateCheck;
import sn.fidju.ride.HailedRideRequest.PlaceBody;
import sn.fidju.ride.HailedRideRequest.PointBody;
import sn.fidju.ride.RideViews.PassengerSummary;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.shared.GeoPoint;

/**
 * Règles de la course commandée depuis l'app passager ({@code createPassengerRide}, L1-RID-01), sans base ni contexte
 * Spring : contrôle du corps {@code PassengerRideCreate}, empreinte d'idempotence, reprise de l'estimation, transitions,
 * compte du passager conservé, vue {@code passenger} et masquage des données dans les {@code toString()}.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires, identifiants tirés au hasard.
 */
class PassengerRideRulesTests {

    private static final Instant NOW = Instant.parse("2026-11-22T09:00:00Z");
    private static final UUID ESTIMATE = UUID.randomUUID();
    private static final UUID PASSENGER = UUID.randomUUID();

    // ---------------------------------------------------------------- corps PassengerRideCreate

    @Test
    void aCompleteBodyIsKept() {
        UUID landmark = UUID.randomUUID();
        PassengerRideOrder order = RideRules.passengerOrder(new PassengerRideRequest(
                ESTIMATE,
                new PlaceBody(new PointBody(0.1, 0.2), "Départ fictif", landmark),
                new PlaceBody(new PointBody(0.3, 0.4), null, null),
                "WAVE"));

        assertThat(order.priceEstimateId()).isEqualTo(ESTIMATE);
        assertThat(order.pickup().point()).isEqualTo(new GeoPoint(0.1, 0.2));
        assertThat(order.pickup().label()).isEqualTo("Départ fictif");
        assertThat(order.pickup().landmarkId()).isEqualTo(landmark);
        assertThat(order.dropoff().point()).isEqualTo(new GeoPoint(0.3, 0.4));
        assertThat(order.paymentMethod()).isEqualTo(PaymentMethod.WAVE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CASH", "WAVE", "ORANGE_MONEY"})
    void everyPaymentMethodOfTheContractIsReadAndOrangeMoneyIsRefusedLaterByTheService(String method) {
        assertThat(RideRules.passengerOrder(request(method)).paymentMethod()).isEqualTo(PaymentMethod.valueOf(method));
    }

    @Test
    void eachMissingOrInvalidFieldIsNamedInTheContractOrder() {
        PlaceBody place = new PlaceBody(new PointBody(0.1, 0.2), null, null);
        assertRefusedOn(new PassengerRideRequest(null, place, place, "CASH"), "priceEstimateId");
        assertRefusedOn(new PassengerRideRequest(ESTIMATE, null, place, "CASH"), "pickup");
        assertRefusedOn(new PassengerRideRequest(ESTIMATE, place, null, "CASH"), "dropoff");
        assertRefusedOn(
                new PassengerRideRequest(ESTIMATE, place, new PlaceBody(null, null, null), "CASH"), "dropoff.point");
        assertRefusedOn(
                new PassengerRideRequest(ESTIMATE, place, new PlaceBody(new PointBody(91.0, 0.2), null, null), "CASH"),
                "dropoff.point.lat");
        assertRefusedOn(
                new PassengerRideRequest(ESTIMATE, new PlaceBody(new PointBody(0.1, 0.2), "l".repeat(201), null),
                        place, "CASH"),
                "pickup.label");
        // Le contrat rend paymentMethod obligatoire et ne fixe aucune valeur par défaut.
        assertRefusedOn(new PassengerRideRequest(ESTIMATE, place, place, null), "paymentMethod");
        assertRefusedOn(new PassengerRideRequest(ESTIMATE, place, place, "cash"), "paymentMethod");
        assertRefusedOn(new PassengerRideRequest(ESTIMATE, place, place, "CARTE"), "paymentMethod");
        assertThatThrownBy(() -> RideRules.passengerOrder(null)).isInstanceOf(RideException.class);
    }

    @Test
    void aLabelAtItsMaximumLengthIsAccepted() {
        PlaceBody place = new PlaceBody(new PointBody(0.1, 0.2), "é".repeat(200), null);
        assertThat(RideRules.passengerOrder(new PassengerRideRequest(ESTIMATE, place, place, "CASH"))
                        .dropoff()
                        .label())
                .hasSize(200);
    }

    // ---------------------------------------------------------------- empreinte de la requête

    @Test
    void theFingerprintDistinguishesEveryField() {
        PassengerRideOrder base = RideRules.passengerOrder(request("CASH"));
        String fingerprint = RideRules.fingerprint(base);

        assertThat(RideRules.fingerprint(RideRules.passengerOrder(request("CASH")))).isEqualTo(fingerprint);
        PlaceBody place = new PlaceBody(new PointBody(0.1, 0.2), null, null);
        for (PassengerRideRequest other : new PassengerRideRequest[] {
            new PassengerRideRequest(UUID.randomUUID(), place, place, "CASH"),
            new PassengerRideRequest(ESTIMATE, new PlaceBody(new PointBody(0.1, 0.3), null, null), place, "CASH"),
            new PassengerRideRequest(ESTIMATE, place, new PlaceBody(new PointBody(0.1, 0.2), "a", null), "CASH"),
            new PassengerRideRequest(ESTIMATE, place, new PlaceBody(new PointBody(0.1, 0.2), null, ESTIMATE), "CASH"),
            new PassengerRideRequest(ESTIMATE, place, place, "WAVE"),
        }) {
            assertThat(RideRules.fingerprint(RideRules.passengerOrder(other))).isNotEqualTo(fingerprint);
        }
    }

    // ---------------------------------------------------------------- course à sa création

    @Test
    void anAppRideTakesItsAmountsFromTheEstimateAndKeepsThePassengerAccount() {
        PassengerRideOrder order = RideRules.passengerOrder(request("WAVE"));
        UUID fare = UUID.randomUUID();
        EstimateCheck.Valid estimate = new EstimateCheck.Valid(
                ESTIMATE, fare, 650L, 150L, 500L, new GeoPoint(0.1, 0.2), new GeoPoint(0.1, 0.2));
        UUID id = UUID.randomUUID();

        StoredRide requested = StoredRide.requestedByPassenger(id, PASSENGER, order, estimate, NOW, null);

        assertThat(requested.id()).isEqualTo(id);
        assertThat(requested.origin()).isEqualTo(RideOrigin.APP);
        assertThat(requested.status()).isEqualTo(RideStatus.DEMANDEE);
        assertThat(requested.version()).isEqualTo(1L);
        assertThat(requested.revision()).isEqualTo(1L);
        assertThat(requested.passengerId()).isEqualTo(PASSENGER);
        assertThat(requested.customer()).isNull();
        assertThat(requested.driverId()).isNull();
        assertThat(requested.vehicleId()).isNull();
        assertThat(requested.shiftId()).isNull();
        assertThat(requested.driverNote()).isNull();
        assertThat(requested.fareId()).isEqualTo(fare);
        assertThat(requested.announcedPriceXof()).isEqualTo(650L);
        assertThat(requested.discountXof()).isEqualTo(150L);
        assertThat(requested.amountDueXof()).isEqualTo(500L);
        assertThat(requested.paymentMethod()).isEqualTo(PaymentMethod.WAVE);
        assertThat(requested.priceEstimateId()).isEqualTo(ESTIMATE);
        assertThat(requested.pickup()).isEqualTo(order.pickup());
        assertThat(requested.dropoff()).isEqualTo(order.dropoff());
        assertThat(requested.createdAt()).isEqualTo(NOW);
        assertThat(requested.startedAt()).isNull();
        assertThat(requested.cancellation()).isNull();
        assertThat(requested.paid()).isNull();

        StoredRide searching = requested.movedTo(RideStatus.RECHERCHE);
        assertThat(searching.status()).isEqualTo(RideStatus.RECHERCHE);
        assertThat(searching.version()).isEqualTo(2L);
        assertThat(searching.revision()).isEqualTo(2L);
        assertThat(searching).usingRecursiveComparison()
                .ignoringFields("status", "version", "revision")
                .isEqualTo(requested);
    }

    @Test
    void thePassengerAccountSurvivesEveryTransitionOfTheRide() {
        StoredRide searching = appRide().movedTo(RideStatus.RECHERCHE);

        assertThat(searching.cancelled(PASSENGER, Role.PASSENGER, "Motif fictif", NOW).passengerId())
                .isEqualTo(PASSENGER);
        assertThat(searching.movedTo(RideStatus.SUR_PLACE).passengerId()).isEqualTo(PASSENGER);
        StoredRide finished = searching.movedTo(RideStatus.EN_COURSE).completed(null, NOW);
        assertThat(finished.passengerId()).isEqualTo(PASSENGER);
        assertThat(finished.paid(UUID.randomUUID(), 500L, NOW).passengerId()).isEqualTo(PASSENGER);
        assertThat(finished.withoutErasedPlaces().passengerId()).isEqualTo(PASSENGER);
    }

    @Test
    void anAppRideNeedsAPassengerAccount() {
        PassengerRideOrder order = RideRules.passengerOrder(request("CASH"));
        EstimateCheck.Valid estimate = estimate();

        assertThatThrownBy(() -> StoredRide.requestedByPassenger(UUID.randomUUID(), null, order, estimate, NOW, null))
                .isInstanceOf(NullPointerException.class);
    }

    // ---------------------------------------------------------------- vue passenger

    /**
     * Course de l'app : {@code passenger.id} est le compte, {@code displayName} et {@code phoneNumber} restent nuls
     * (pas de profil passager), pour tout lecteur et à tout statut. Le chauffeur seul ne reçoit pas le compte
     * (ADR 0069, décision 3).
     */
    @Test
    void anAppRideShowsTheAccountButNeitherNameNorPhone() {
        StoredRide ride = appRide();
        for (Set<Role> roles : List.of(
                Set.of(Role.DRIVER), Set.of(Role.OPERATOR), Set.of(Role.SUPPORT), Set.of(Role.PASSENGER))) {
            PassengerSummary summary = PassengerSummary.of(ride, new RideReader(UUID.randomUUID(), roles));
            assertThat(summary).as(roles.toString()).isNotNull();
            if (roles.equals(Set.of(Role.DRIVER))) {
                assertThat(summary.id()).as(roles.toString()).isNull();
            } else {
                assertThat(summary.id()).as(roles.toString()).isEqualTo(PASSENGER);
            }
            assertThat(summary.displayName()).isNull();
            assertThat(summary.phoneNumber()).isNull();
        }
        RideView view = RideView.of(ride, null, new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR)));
        assertThat(view.origin()).isEqualTo(RideOrigin.APP);
        assertThat(view.passenger().id()).isEqualTo(PASSENGER);
        assertThat(view.customerLanguage()).isNull();
    }

    /** Le passager d'une course anonymisée (V38) garde son compte : même vue, aucun nom ni numéro. */
    @Test
    void anAnonymizedAppRideStillShowsTheAccount() {
        StoredRide anonymized = appRide().withoutErasedPlaces();

        assertThat(PassengerSummary.of(anonymized, new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR))).id())
                .isEqualTo(PASSENGER);
    }

    /** Course hélée ou saisie par l'opérateur : pas de compte passager, vue inchangée. */
    @Test
    void otherOriginsStillHaveNoPassengerAccount() {
        StoredRide operator = StoredRide.requestedByOperator(
                UUID.randomUUID(),
                new OperatorRideOrder(
                        ESTIMATE,
                        new Customer(sn.fidju.shared.PhoneNumber.of("+221700000009"), null, null),
                        new Place(new GeoPoint(0.1, 0.2), null, null),
                        new Place(new GeoPoint(0.1, 0.2), null, null),
                        PaymentMethod.CASH,
                        null),
                estimate(),
                NOW, null);

        assertThat(operator.passengerId()).isNull();
        assertThat(PassengerSummary.of(operator, new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR))).id())
                .isNull();
    }

    // ---------------------------------------------------------------- lecture par le passager

    @Test
    void aPassengerReadsOnlyTheRidesOfItsAccount() {
        StoredRide ride = appRide();

        assertThat(new RideReader(PASSENGER, Set.of(Role.PASSENGER)).canRead(ride)).isTrue();
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.PASSENGER)).canRead(ride)).isFalse();
    }

    /** Une course sans compte passager (hélée, saisie par l'opérateur) n'est lisible d'aucun passager. */
    @Test
    void aRideWithoutAPassengerAccountIsReadByNoPassenger() {
        StoredRide operator = StoredRide.requestedByOperator(
                UUID.randomUUID(),
                new OperatorRideOrder(
                        ESTIMATE,
                        new Customer(sn.fidju.shared.PhoneNumber.of("+221700000009"), null, null),
                        new Place(new GeoPoint(0.1, 0.2), null, null),
                        new Place(new GeoPoint(0.1, 0.2), null, null),
                        PaymentMethod.CASH,
                        null),
                estimate(),
                NOW, null);

        assertThat(operator.passengerId()).isNull();
        assertThat(new RideReader(PASSENGER, Set.of(Role.PASSENGER)).canRead(operator)).isFalse();
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.PASSENGER)).canRead(operator)).isFalse();
    }

    @Test
    void thePassengerScopeYieldsToTheDriverAndTheBackOffice() {
        assertThat(new RideReader(PASSENGER, Set.of(Role.PASSENGER)).isPassengerOnly()).isTrue();
        assertThat(new RideReader(PASSENGER, Set.of(Role.PASSENGER, Role.DRIVER)).isPassengerOnly()).isFalse();
        assertThat(new RideReader(PASSENGER, Set.of(Role.PASSENGER, Role.OPERATOR)).isPassengerOnly()).isFalse();
        assertThat(new RideReader(PASSENGER, Set.of(Role.DRIVER)).isPassengerOnly()).isFalse();
        // Le back-office garde l'accès à toutes les courses, la course de l'app comprise.
        assertThat(new RideReader(UUID.randomUUID(), Set.of(Role.PASSENGER, Role.SUPPORT)).canRead(appRide()))
                .isTrue();
    }

    /**
     * Contrat 3.25.0 et ADR 0084 (décision 3) : le passager reçoit le rôle de l'auteur de l'annulation, jamais son
     * compte, et jamais le motif écrit par le chauffeur ; le chauffeur et le back-office reçoivent toujours le motif.
     */
    @Test
    void thePassengerNeverReceivesTheAccountNorTheReasonOfTheDriverWhoCancelled() {
        UUID driver = UUID.randomUUID();
        StoredRide cancelled = appRide().cancelled(driver, Role.DRIVER, "Motif fictif", NOW);

        RideView seenByPassenger = RideView.of(cancelled, null, new RideReader(PASSENGER, Set.of(Role.PASSENGER)));
        assertThat(seenByPassenger.cancellation().cancelledBy().userId()).isNull();
        assertThat(seenByPassenger.cancellation().cancelledBy().role()).isEqualTo("DRIVER");
        assertThat(seenByPassenger.cancellation().reason()).isNull();
        assertThat(seenByPassenger.passenger().id()).isEqualTo(PASSENGER);

        for (Role role : List.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT)) {
            RideView backOffice = RideView.of(cancelled, null, new RideReader(UUID.randomUUID(), Set.of(role)));
            assertThat(backOffice.cancellation().cancelledBy().userId()).as(role.name()).isEqualTo(driver);
            assertThat(backOffice.cancellation().reason()).as(role.name()).isEqualTo("Motif fictif");
        }
        RideView seenByDriver = RideView.of(cancelled, null, new RideReader(driver, Set.of(Role.DRIVER)));
        assertThat(seenByDriver.cancellation().cancelledBy().userId()).isEqualTo(driver);
        assertThat(seenByDriver.cancellation().reason()).isEqualTo("Motif fictif");
    }

    // ---------------------------------------------------------------- données masquées

    @Test
    void noToStringRevealsACoordinateALabelOrThePassengerAccount() {
        PassengerRideRequest request = new PassengerRideRequest(
                ESTIMATE,
                new PlaceBody(new PointBody(0.4242424242, 0.7373737373), "Repère fictif", null),
                new PlaceBody(new PointBody(0.5151515151, 0.6262626262), "Repère fictif", null),
                "CASH");
        PassengerRideOrder order = RideRules.passengerOrder(request);
        StoredRide ride = StoredRide.requestedByPassenger(UUID.randomUUID(), PASSENGER, order, estimate(), NOW, null);
        RideIdempotency.Call call = new RideIdempotency.Call(
                PASSENGER, UUID.randomUUID(), "createPassengerRide", RideRules.fingerprint(order), 201, "/");

        for (Object value : new Object[] {request, order, ride, call}) {
            assertThat(value.toString())
                    .as(value.getClass().getSimpleName())
                    .doesNotContain("0.4242")
                    .doesNotContain("0.7373")
                    .doesNotContain("0.5151")
                    .doesNotContain("0.6262")
                    .doesNotContain("Repère fictif");
        }
    }

    // ---------------------------------------------------------------- outils

    private static PassengerRideRequest request(String paymentMethod) {
        PlaceBody place = new PlaceBody(new PointBody(0.1, 0.2), null, null);
        return new PassengerRideRequest(ESTIMATE, place, place, paymentMethod);
    }

    private static EstimateCheck.Valid estimate() {
        return new EstimateCheck.Valid(
                ESTIMATE, UUID.randomUUID(), 500L, 0L, 500L, new GeoPoint(0.1, 0.2), new GeoPoint(0.1, 0.2));
    }

    private static StoredRide appRide() {
        return StoredRide.requestedByPassenger(
                UUID.randomUUID(), PASSENGER, RideRules.passengerOrder(request("CASH")), estimate(), NOW, null);
    }

    private static void assertRefusedOn(PassengerRideRequest request, String field) {
        assertThatThrownBy(() -> RideRules.passengerOrder(request)).isInstanceOfSatisfying(RideException.class, e -> {
            assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
            assertThat(e.field()).isEqualTo(field);
        });
    }
}
