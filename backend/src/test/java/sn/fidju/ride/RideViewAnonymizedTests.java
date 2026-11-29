package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Vue {@code Ride} d'une course anonymisée (L1-RID-05, partie 4 ; contrat 3.12.0, schéma {@code Ride}, « Course
 * anonymisée »), sans base : {@code anonymizedAt} rendu, {@code pickup} et motif d'annulation absents (clé non écrite),
 * arrivée, langue, nom et numéro à {@code null}, montants et identifiants inchangés. Données fictives.
 */
class RideViewAnonymizedTests {

    private static final JsonMapper JSON = JsonMapper.builder()
            .findAndAddModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private static final Instant CREATED = Instant.parse("2025-10-30T08:00:00Z");
    private static final Instant ANONYMIZED = Instant.parse("2026-10-30T09:00:00Z");
    private static final UUID FARE = UUID.fromString("0190d0a0-0000-7000-8000-00000000e001");
    private static final UUID PASSENGER = UUID.fromString("0190d0a0-0000-7000-8000-00000000e002");
    private static final UUID OPERATOR = UUID.fromString("0190d0a0-0000-7000-8000-00000000e003");
    private static final Place PICKUP = new Place(new GeoPoint(0.1, 0.2), "Départ fictif de vue", null);
    private static final Place DROPOFF = new Place(new GeoPoint(0.3, 0.4), "Arrivée fictive de vue", null);
    private static final Customer CUSTOMER =
            new Customer(PhoneNumber.of("+221700000009"), "Cliente Fictive de vue", sn.fidju.shared.Language.FR);
    private static final String REASON = "Motif fictif de vue";

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "PASSENGER", "DRIVER"})
    void aHailedRideWithoutDestinationIsServedWithoutPickupToEveryRole(Role role) throws Exception {
        StoredRide ride = ride(RideOrigin.HELEE, RideStatus.EN_COURSE, null, null, null, null, ANONYMIZED);

        JsonNode view = serve(ride, role);

        assertAnonymized(view);
        assertThat(view.path("passenger").isNull()).isTrue();
        assertThat(view.path("announcedPriceXof").asLong()).isEqualTo(500L);
        assertThat(view.path("status").asText()).isEqualTo("EN_COURSE");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "DRIVER"})
    void anAnonymizedOperatorRideKeepsAnEmptyPassengerSummary(Role role) throws Exception {
        StoredRide ride = ride(RideOrigin.OPERATEUR, RideStatus.RECHERCHE, null, null, null, null, ANONYMIZED);

        JsonNode view = serve(ride, role);

        assertAnonymized(view);
        assertThat(view.path("passenger").isObject()).isTrue();
        assertThat(view.path("passenger").path("displayName").isNull()).isTrue();
        assertThat(view.path("passenger").path("phoneNumber").isNull()).isTrue();
    }

    @Test
    void anAnonymizedAppRideKeepsThePassengerAccountOnly() throws Exception {
        StoredRide ride = ride(RideOrigin.APP, RideStatus.RECHERCHE, null, null, null, PASSENGER, ANONYMIZED);

        JsonNode view = serve(ride, Role.PASSENGER);

        assertAnonymized(view);
        assertThat(view.path("passenger").path("id").asText()).isEqualTo(PASSENGER.toString());
        assertThat(view.path("passenger").path("displayName").isNull()).isTrue();
        assertThat(view.path("passenger").path("phoneNumber").isNull()).isTrue();
    }

    @Test
    void aCancelledAnonymizedRideKeepsItsCancellationWithoutTheReason() throws Exception {
        StoredRide.Cancellation cancellation =
                new StoredRide.Cancellation(OPERATOR, Role.OPERATOR, null, RideStatus.RECHERCHE, CREATED.plusSeconds(60));
        StoredRide ride = ride(RideOrigin.OPERATEUR, RideStatus.ANNULEE, null, null, cancellation, null, ANONYMIZED);

        JsonNode view = serve(ride, Role.OPERATOR);

        assertAnonymized(view);
        assertThat(view.path("cancellation").has("reason")).isFalse();
        assertThat(view.path("cancellation").path("fromStatus").asText()).isEqualTo("RECHERCHE");
        assertThat(view.path("cancellation").path("cancelledBy").path("role").asText()).isEqualTo("OPERATOR");
        assertThat(view.path("cancelledAt").isTextual()).isTrue();
    }

    @Test
    void aRideNotYetAnonymizedKeepsItsPickupItsReasonAndNoAnonymizationDate() throws Exception {
        StoredRide.Cancellation cancellation =
                new StoredRide.Cancellation(OPERATOR, Role.OPERATOR, REASON, RideStatus.RECHERCHE, CREATED.plusSeconds(60));
        StoredRide ride = ride(RideOrigin.OPERATEUR, RideStatus.ANNULEE, PICKUP, CUSTOMER, cancellation, null, null);

        JsonNode view = serve(ride, Role.OPERATOR);

        assertThat(view.path("pickup").path("label").asText()).isEqualTo("Départ fictif de vue");
        assertThat(view.path("cancellation").path("reason").asText()).isEqualTo(REASON);
        assertThat(view.path("passenger").path("phoneNumber").asText()).isEqualTo("+221700000009");
        assertThat(view.path("customerLanguage").asText()).isEqualTo("fr");
        assertThat(view.has("anonymizedAt") && !view.path("anonymizedAt").isNull()).isFalse();
    }

    @Test
    void theAnonymizedFormIsTheOneTheRealtimeObjectUsesToo() throws Exception {
        // Même construction que le message temps réel (RideRealtimeMessages) : RideView.of avec le lecteur du back-office.
        StoredRide ride = ride(RideOrigin.OPERATEUR, RideStatus.TERMINEE, null, null, null, null, ANONYMIZED);

        JsonNode view = JSON.valueToTree(RideView.of(ride, null, RideReader.FLEET_RIDES_AUDIENCE));

        assertAnonymized(view);
        assertThat(view.path("status").asText()).isEqualTo("TERMINEE");
        assertThat(view.path("amountDueXof").asLong()).isEqualTo(500L);
    }

    @Test
    void theViewNeverShowsAnythingInItsToString() {
        StoredRide ride = ride(RideOrigin.OPERATEUR, RideStatus.RECHERCHE, PICKUP, CUSTOMER, null, null, null);

        String text = RideView.of(ride, null, RideReader.FLEET_RIDES_AUDIENCE).toString();

        assertThat(text).doesNotContain("Départ fictif de vue").doesNotContain("+221700000009").doesNotContain("Cliente");
    }

    private static JsonNode serve(StoredRide ride, Role role) {
        RideReader reader = role == Role.DRIVER
                ? new RideReader(UUID.randomUUID(), Set.of(role), UUID.randomUUID())
                : new RideReader(PASSENGER, Set.of(role));
        return JSON.valueToTree(RideView.of(ride, null, reader));
    }

    private static void assertAnonymized(JsonNode view) {
        assertThat(view.path("anonymizedAt").isTextual()).isTrue();
        assertThat(view.has("pickup")).as("pickup absent").isFalse();
        assertThat(view.has("dropoff") && view.path("dropoff").isNull()).as("dropoff null").isTrue();
        assertThat(view.has("customerLanguage") && view.path("customerLanguage").isNull())
                .as("customerLanguage null")
                .isTrue();
        assertThat(view.toString())
                .doesNotContain("Départ fictif de vue")
                .doesNotContain("Arrivée fictive de vue")
                .doesNotContain("+221700000009")
                .doesNotContain("Cliente Fictive")
                .doesNotContain(REASON);
    }

    private static StoredRide ride(
            RideOrigin origin,
            RideStatus status,
            Place pickup,
            Customer customer,
            StoredRide.Cancellation cancellation,
            UUID passengerId,
            Instant anonymizedAt) {
        return new StoredRide(
                UUID.randomUUID(),
                origin,
                status,
                1L,
                2L,
                null,
                null,
                null,
                pickup,
                pickup == null ? null : DROPOFF,
                FARE,
                500L,
                0L,
                500L,
                PaymentMethod.CASH,
                customer,
                null,
                null,
                CREATED,
                null,
                null,
                null,
                null,
                cancellation,
                null,
                passengerId,
                null,
                anonymizedAt);
    }
}
