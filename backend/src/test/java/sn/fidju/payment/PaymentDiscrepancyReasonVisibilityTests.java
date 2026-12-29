package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.account.Role;
import sn.fidju.ride.RidePaymentUpdates;
import sn.fidju.ride.RidePaymentUpdates.PayableRide;
import sn.fidju.ride.RidePaymentUpdates.SucceededPayment;
import sn.fidju.ride.RideStatus;

/**
 * Motif d'écart d'un encaissement ({@code Payment.discrepancyReason}) selon le lecteur, sans base ni contexte Spring
 * (arbitrage du product owner titulaire du 6 novembre 2026, question 40, contrat 3.5.0) :
 *
 * <ul>
 *   <li>réponses REST ({@link PaymentView#of(StoredPayment, PaymentReader)}, forme commune de {@code recordCashPayment}
 *       et des futures {@code getPayment}, {@code listRidePayments} et {@code lastPayment} de
 *       {@code listUnpaidRides}) : clé écrite pour le chauffeur auteur, le gestionnaire de flotte et l'administrateur ;
 *       clé absente pour le passager, l'opérateur, le support, tout autre chauffeur et la tablette ;
 *   <li>messages du sujet de la course ({@link PaymentView#forRideTopic}, {@code data.payment} de
 *       {@code PAYMENT_RECEIVED} et {@code PAYMENT_STATUS_CHANGED}) : ni motif ni {@code checkoutUrl}, clés jamais
 *       écrites ;
 *   <li>le paiement transmis au module Courses ({@link SucceededPayment}) ne porte pas le motif
 *       ({@code evenements-modules.md}, section 3.8).
 * </ul>
 *
 * <p>Le JSON est produit par un {@link ObjectMapper} aux réglages par défaut, comme celui du cœur (inclusion de toutes
 * les valeurs, {@code null} compris).
 *
 * <p><strong>Données de test fictives</strong> : motif inventé, identifiants tirés au hasard.
 */
class PaymentDiscrepancyReasonVisibilityTests {

    private static final ObjectMapper JSON = JsonMapper.builder().findAndAddModules().build();
    private static final String REASON = "Motif fictif d'écart de test";
    private static final String KEY = "discrepancyReason";
    private static final Instant NOW = Instant.parse("2026-11-06T09:00:00Z");

    private static final UUID AUTHOR = UUID.randomUUID();
    private static final UUID OTHER_DRIVER = UUID.randomUUID();

    /** Lecteurs de chaque rôle du contrat, et attendu : motif rendu ou non. */
    static Stream<Arguments> readers() {
        return Stream.of(
                Arguments.of("chauffeur auteur", reader(AUTHOR, Role.DRIVER), true),
                Arguments.of("autre chauffeur", reader(OTHER_DRIVER, Role.DRIVER), false),
                Arguments.of("passager", reader(UUID.randomUUID(), Role.PASSENGER), false),
                Arguments.of("opérateur", reader(UUID.randomUUID(), Role.OPERATOR), false),
                Arguments.of("support", reader(UUID.randomUUID(), Role.SUPPORT), false),
                Arguments.of("gestionnaire de flotte", reader(UUID.randomUUID(), Role.FLEET_MANAGER), true),
                Arguments.of("administrateur", reader(UUID.randomUUID(), Role.ADMIN), true),
                Arguments.of("tablette", reader(UUID.randomUUID(), Role.TABLET), false),
                // Même sub que l'auteur, sans le rôle DRIVER : ce n'est pas le chauffeur auteur.
                Arguments.of("sub de l'auteur en passager", reader(AUTHOR, Role.PASSENGER), false),
                Arguments.of("sub de l'auteur en opérateur", reader(AUTHOR, Role.OPERATOR), false),
                Arguments.of("sub de l'auteur en support", reader(AUTHOR, Role.SUPPORT), false),
                Arguments.of("aucun rôle du contrat", new PaymentReader(AUTHOR, Set.of("ROLE_offline_access")), false));
    }

    // ---------------------------------------------------------------- réponses REST

    @ParameterizedTest(name = "{0} : motif rendu = {2}")
    @MethodSource("readers")
    void theReasonIsRenderedOnlyToTheAuthorTheFleetManagerAndTheAdministrator(
            String name, PaymentReader reader, boolean sees) {
        StoredPayment payment = cashPaymentBy(AUTHOR, REASON);

        assertThat(reader.seesDiscrepancyReason(payment)).as(name).isEqualTo(sees);
        JsonNode json = JSON.valueToTree(PaymentView.of(payment, reader));
        if (sees) {
            assertThat(json.get(KEY).asText()).as(name).isEqualTo(REASON);
        } else {
            assertThat(json.has(KEY)).as(name).isFalse();
            assertThat(json.toString()).as(name).doesNotContain(REASON);
        }
        // Le reste du paiement est rendu à tous.
        assertThat(json.get("id").asText()).isEqualTo(payment.id().toString());
        assertThat(json.get("amountXof").asLong()).isEqualTo(350L);
        assertThat(json.get("amountDueXof").asLong()).isEqualTo(400L);
        assertThat(json.get("recordedBy").get("userId").asText()).isEqualTo(AUTHOR.toString());
        assertThat(json.has("checkoutUrl")).isTrue();
    }

    @ParameterizedTest(name = "{0} : clé présente à null = {2}")
    @MethodSource("readers")
    void withoutReasonTheKeyIsNullForAuthorizedReadersAndAbsentForTheOthers(
            String name, PaymentReader reader, boolean sees) {
        JsonNode json = JSON.valueToTree(PaymentView.of(cashPaymentBy(AUTHOR, null), reader));

        assertThat(json.has(KEY)).as(name).isEqualTo(sees);
        if (sees) {
            assertThat(json.get(KEY).isNull()).as(name).isTrue();
        }
    }

    @Test
    void aPaymentWithoutAuthorRendersItsReasonOnlyToTheFleetManagerAndTheAdministrator() {
        StoredPayment system = withAuthor(cashPaymentBy(AUTHOR, REASON), null, null);

        assertThat(reader(AUTHOR, Role.DRIVER).seesDiscrepancyReason(system)).isFalse();
        assertThat(reader(UUID.randomUUID(), Role.FLEET_MANAGER).seesDiscrepancyReason(system)).isTrue();
        assertThat(reader(UUID.randomUUID(), Role.ADMIN).seesDiscrepancyReason(system)).isTrue();
    }

    @Test
    void theSameUserRecordedWithAnotherRoleIsNotTheAuthoringDriver() {
        StoredPayment byOperator = withAuthor(cashPaymentBy(AUTHOR, REASON), AUTHOR, "OPERATOR");

        assertThat(reader(AUTHOR, Role.DRIVER).seesDiscrepancyReason(byOperator)).isFalse();
    }

    @Test
    void aBackOfficeRoleCarriedWithAnotherRoleStillSeesTheReason() {
        StoredPayment payment = cashPaymentBy(AUTHOR, REASON);

        assertThat(new PaymentReader(OTHER_DRIVER, Set.of(Role.SUPPORT.authority(), Role.ADMIN.authority()))
                        .seesDiscrepancyReason(payment))
                .isTrue();
    }

    @Test
    void theReaderAuthoritiesAreTheContractRoles() {
        assertThat(PaymentReader.DRIVER_AUTHORITY).isEqualTo(Role.DRIVER.authority());
        assertThat(PaymentReader.FLEET_MANAGER_AUTHORITY).isEqualTo(Role.FLEET_MANAGER.authority());
        assertThat(PaymentReader.ADMIN_AUTHORITY).isEqualTo(Role.ADMIN.authority());
        assertThat(StoredPayment.DRIVER_ROLE).isEqualTo(Role.DRIVER.name());
    }

    // ---------------------------------------------------------------- messages du sujet de la course

    /**
     * data.payment des messages : « sans checkoutUrl ni discrepancyReason » (websocket.md, section 3.4). La forme ne
     * prend aucun abonné en paramètre : elle est la même pour tous, auteur, gestionnaire et administrateur compris.
     */
    @ParameterizedTest(name = "message, motif saisi : {0}")
    @NullSource
    @ValueSource(strings = REASON)
    void theRideTopicFormCarriesNeitherTheReasonNorTheCheckoutUrl(String reason) {
        PaymentView message = PaymentView.forRideTopic(cashPaymentBy(AUTHOR, reason));
        JsonNode json = JSON.valueToTree(message);

        assertThat(message.discrepancy()).isNull();
        assertThat(message.checkout()).isNull();
        assertThat(json.has(KEY)).isFalse();
        assertThat(json.has("checkoutUrl")).isFalse();
        assertThat(json.toString()).doesNotContain(REASON);
        // Le reste du paiement est porté par le message.
        assertThat(json.get("revision").asLong()).isEqualTo(1L);
        assertThat(json.get("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(json.has("providerReference")).isTrue();
        assertThat(json.has("recordedBy")).isTrue();
    }

    @Test
    void aRestResponseAlwaysWritesTheCheckoutUrlKey() {
        JsonNode json = JSON.valueToTree(
                PaymentView.of(cashPaymentBy(AUTHOR, REASON), reader(OTHER_DRIVER, Role.OPERATOR)));

        assertThat(json.has("checkoutUrl")).isTrue();
        assertThat(json.get("checkoutUrl").isNull()).isTrue();
    }

    @Test
    void theRideModuleNeverReceivesTheReason() {
        assertThat(Arrays.stream(SucceededPayment.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly(
                        "paymentId",
                        "amountXof",
                        "recordedByDriverId",
                        "occurredAt",
                        "message",
                        "cancelledPayments",
                        "statusChanged")
                .noneMatch(component -> component.toLowerCase().contains("reason"));
        assertThat(Arrays.stream(RidePaymentUpdates.PaymentMessage.class.getRecordComponents())
                        .map(RecordComponent::getName))
                .doesNotContain("discrepancyReason", "checkoutUrl");
        // Les paiements annulés sont aussi des PaymentMessage : le type des éléments ne porte ni motif d'écart ni lien.
        java.lang.reflect.ParameterizedType cancelledType = (java.lang.reflect.ParameterizedType)
                Arrays.stream(SucceededPayment.class.getRecordComponents())
                        .filter(component -> component.getName().equals("cancelledPayments"))
                        .findFirst()
                        .orElseThrow()
                        .getGenericType();
        assertThat(cancelledType.getActualTypeArguments()).containsExactly(RidePaymentUpdates.PaymentMessage.class);
        assertThat(Arrays.stream(RidePaymentUpdates.PaymentMessage.class.getRecordComponents())
                        .map(component -> component.getName().toLowerCase()))
                .noneMatch(name -> name.contains("discrepancy") || name.contains("checkout"));
    }

    /**
     * Le paiement transmis pour {@code PAYMENT_RECEIVED} s'écrit comme {@code data.payment} de la forme du sujet de la
     * course : mêmes clés, mêmes valeurs, ni motif d'écart ni lien de paiement, nulls écrits.
     */
    @Test
    void theMessageHandedToTheRideModuleIsWrittenLikeThePaymentOfTheRideTopic() throws Exception {
        StoredPayment payment = cashPaymentBy(AUTHOR, REASON);

        JsonNode topic = JSON.readTree(JSON.writeValueAsString(PaymentView.forRideTopic(payment)));
        JsonNode message = JSON.readTree(JSON.writeValueAsString(PaymentView.forRideTopic(payment).toMessage()));

        assertThat(message).isEqualTo(topic);
        assertThat(message.has(KEY)).isFalse();
        assertThat(message.has("checkoutUrl")).isFalse();
        assertThat(message.toString()).doesNotContain(REASON);
        assertThat(message.get("method").asText()).isEqualTo("CASH");
        assertThat(message.get("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(message.get("revision").asLong()).isEqualTo(1L);
        assertThat(message.get("providerReference").isNull()).isTrue();
        assertThat(message.get("recordedBy").get("userId").asText()).isEqualTo(AUTHOR.toString());
        assertThat(message.get("recordedBy").get("role").asText()).isEqualTo("DRIVER");
    }

    // ---------------------------------------------------------------- outils

    private static PaymentReader reader(UUID userId, Role role) {
        return new PaymentReader(userId, Set.of(role.authority()));
    }

    /** Encaissement de 350 XOF pour 400 XOF dus, par le chauffeur donné. */
    private static StoredPayment cashPaymentBy(UUID driver, String reason) {
        UUID ride = UUID.randomUUID();
        PayableRide payable =
                new PayableRide(ride, RideStatus.TERMINEE, driver, UUID.randomUUID(), UUID.randomUUID(), 500L, 400L);
        return StoredPayment.cash(UUID.randomUUID(), payable, driver, new CashPaymentOrder(ride, 350L, reason, NOW), NOW);
    }

    private static StoredPayment withAuthor(StoredPayment p, UUID userId, String role) {
        return new StoredPayment(
                p.id(),
                p.rideId(),
                p.shiftId(),
                p.method(),
                p.channel(),
                p.status(),
                p.revision(),
                p.amountXof(),
                p.announcedPriceXof(),
                p.amountDueXof(),
                p.discrepancyReason(),
                userId,
                role,
                p.occurredAt(),
                p.vehicleId(),
                p.vehiclePlateNumber(),
                p.vehicleFleetNumber(),
                p.idempotencyKey(),
                p.createdAt(),
                p.completedAt());
    }
}
