package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mockito.invocation.Invocation;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.account.Role;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;
import sn.fidju.shared.PassengerAccountMask;
import sn.fidju.shared.RealtimeAudience;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.shared.TestRealtimePublishers;

/**
 * Vue du chauffeur des messages de {@code /topic/rides/{rideId}/status} ({@code docs/api/websocket.md}, section 3.4 ;
 * ADR 0069, décision 3 ; L1-RID-04), sans serveur : un même message sous trois vues (back-office, passager, chauffeur),
 * le chauffeur sans l'identifiant du compte passager (clés absentes, rôle gardé). Données fictives.
 */
class RideDriverRealtimeMessagesTests {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000008a1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000008b1");
    private static final UUID OPERATOR = UUID.fromString("0190d0a0-0000-7000-8000-0000000008c1");
    private static final UUID PAYMENT = UUID.fromString("0190d0a0-0000-7000-8000-0000000008d1");

    private final ObjectMapper mapper = RideRealtimeMessagesTests.mapper();
    private final SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
    private final FleetService fleet = mock(FleetService.class);
    private final RideRealtimeMessages messages = new RideRealtimeMessages(
            TestRealtimePublishers.of(messaging, Clock.fixed(NOW, ZoneOffset.UTC)),
            fleet,
            mock(RideDrivers.class),
            mapper);

    @AfterEach
    void closeSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private StoredRide assigned(RideStatus status) {
        when(fleet.getVehicle(VEHICLE))
                .thenReturn(new Vehicle(VEHICLE, "ZG-701", "7", "Modèle fictif", 3, 0, VehicleStatus.ACTIVE, null, NOW));
        return DriverPositionRulesTests.ride(status, VEHICLE, SHIFT, NOW);
    }

    private static StoredRide withCancellation(StoredRide base, StoredRide.Cancellation cancellation) {
        return new StoredRide(
                base.id(), base.origin(), RideStatus.ANNULEE, 4L, 4L, base.driverId(), base.vehicleId(), base.shiftId(),
                base.pickup(), base.dropoff(), base.fareId(), base.announcedPriceXof(), base.discountXof(),
                base.amountDueXof(), base.paymentMethod(), base.customer(), base.priceEstimateId(), base.driverNote(),
                base.createdAt(), base.acceptedAt(), base.arrivedAt(), base.startedAt(), base.completedAt(),
                cancellation, null, base.passengerId());
    }

    private static RideStatusChanged transition(StoredRide ride, RideStatus to, RideStatusChanged.Actor actor) {
        return new RideStatusChanged(
                ride.id(), ride.version(), ride.revision(), ride.origin(), RideStatus.ACCEPTEE, to, actor,
                ride.passengerId(), ride.driverId(), ride.vehicleId(), ride.shiftId(), NOW);
    }

    private static RidePaymentUpdates.PaymentMessage payment(StoredRide ride, UUID author, String role) {
        return new RidePaymentUpdates.PaymentMessage(
                PAYMENT, ride.id(), "CASH", "CASH_COLLECTION", "SUCCEEDED", 1L, 500L, 500L, 500L, 0L, 0L, null, null,
                null, new RidePaymentUpdates.PaymentMessage.Author(author, role, null), null, null, NOW, NOW);
    }

    private void commit() {
        var synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        synchronizations.forEach(TransactionSynchronization::afterCommit);
    }

    private static String statusOf(StoredRide ride) {
        return "/topic/rides/" + ride.id() + "/status";
    }

    /** Les messages de {@code type} envoyés à {@code destination} pour la catégorie, dans l'ordre d'envoi. */
    private List<RealtimeMessage> sent(String destination, RealtimeAudience audience, String type) {
        List<RealtimeMessage> found = new ArrayList<>();
        for (Invocation invocation : Mockito.mockingDetails(messaging).getInvocations()) {
            Object[] args = invocation.getArguments();
            if (invocation.getMethod().getName().equals("convertAndSend")
                    && args.length == 3
                    && destination.equals(args[0])
                    && args[2] instanceof Map<?, ?> headers
                    && audience.name().equals(headers.get(RealtimeAudience.HEADER))
                    && args[1] instanceof RealtimeMessage message
                    && message.type().equals(type)) {
                found.add(message);
            }
        }
        return found;
    }

    private RealtimeMessage driverView(StoredRide ride, String type) {
        List<RealtimeMessage> found = sent(statusOf(ride), RealtimeAudience.DRIVER, type);
        assertThat(found).as(type).hasSize(1);
        return found.get(0);
    }

    private JsonNode json(RealtimeMessage message) {
        return mapper.valueToTree(message.data());
    }

    @Test
    void aTransitionByTheOperatorReachesTheDriverInHisViewWithTheSameMessage() {
        StoredRide ride = assigned(RideStatus.ACCEPTEE);
        TransactionSynchronizationManager.initSynchronization();

        messages.statusChanged(
                transition(ride, RideStatus.EN_COURSE, new RideStatusChanged.Actor(OPERATOR, Role.OPERATOR)), ride);
        commit();

        RealtimeMessage backOffice =
                sent(statusOf(ride), RealtimeAudience.BACK_OFFICE, "RIDE_STATUS_CHANGED").get(0);
        RealtimeMessage driver = driverView(ride, "RIDE_STATUS_CHANGED");
        assertThat(driver.messageId()).isEqualTo(backOffice.messageId());
        assertThat(driver.sentAt()).isEqualTo(backOffice.sentAt());
        JsonNode data = json(driver);
        assertThat(data.path("revision").asLong()).isEqualTo(ride.revision());
        assertThat(data.path("version").asLong()).isEqualTo(ride.version());
        assertThat(data.path("toStatus").asText()).isEqualTo("EN_COURSE");
        // Auteur non passager : compte et rôle rendus. Compte du passager : clé absente, jamais « null ».
        assertThat(data.path("actor").path("userId").asText()).isEqualTo(OPERATOR.toString());
        assertThat(data.path("actor").path("role").asText()).isEqualTo("OPERATOR");
        JsonNode viewed = data.path("ride");
        assertThat(viewed.path("passenger").isObject()).isTrue();
        assertThat(viewed.path("passenger").has("id")).isFalse();
        assertThat(driver.data().toString()).doesNotContain(ride.passengerId().toString());
        // Le chauffeur reçoit son service (comme getRide) et le véhicule.
        assertThat(viewed.path("shiftId").asText()).isEqualTo(SHIFT.toString());
        assertThat(viewed.path("vehicle").path("plateNumber").asText()).isEqualTo("ZG-701");
        // Le back-office garde l'identifiant du compte du passager.
        assertThat(json(backOffice).path("ride").path("passenger").path("id").asText())
                .isEqualTo(ride.passengerId().toString());
    }

    /** {@code data.ride} du chauffeur est la vue que {@code getRide} lui sert, au masque près des clés. */
    @Test
    void theDriverRideIsTheViewGetRideServesToTheDriver() {
        StoredRide ride = assigned(RideStatus.ACCEPTEE);
        TransactionSynchronizationManager.initSynchronization();

        messages.updated(ride, List.of("dropoff"));
        commit();

        JsonNode expected = PassengerAccountMask.applyTo(mapper.valueToTree(RideViews.RideView.of(
                ride,
                RideViews.VehicleSummary.of(fleet.getVehicle(VEHICLE)),
                RideReader.driverOf(ride.driverId(), ride.vehicleId()))));
        assertThat(json(driverView(ride, "RIDE_UPDATED")).path("ride")).isEqualTo(expected);
        assertThat(json(driverView(ride, "RIDE_UPDATED")).path("changes").get(0).asText()).isEqualTo("dropoff");
    }

    @Test
    void aTransitionByThePassengerHidesHisAccountFromTheDriverButKeepsTheRole() {
        StoredRide ride = assigned(RideStatus.ACCEPTEE);
        TransactionSynchronizationManager.initSynchronization();

        messages.statusChanged(
                transition(ride, RideStatus.ANNULEE, new RideStatusChanged.Actor(ride.passengerId(), Role.PASSENGER)),
                ride);
        commit();

        JsonNode actor = json(driverView(ride, "RIDE_STATUS_CHANGED")).path("actor");
        assertThat(actor.has("userId")).isFalse();
        assertThat(actor.path("role").asText()).isEqualTo("PASSENGER");
        // Le back-office reçoit, lui, le compte de l'auteur.
        RealtimeMessage backOffice =
                sent(statusOf(ride), RealtimeAudience.BACK_OFFICE, "RIDE_STATUS_CHANGED").get(0);
        assertThat(json(backOffice).path("actor").path("userId").asText()).isEqualTo(ride.passengerId().toString());
    }

    @Test
    void aCancellationByThePassengerHidesHisAccountInTheDriverRide() {
        StoredRide base = assigned(RideStatus.ACCEPTEE);
        StoredRide ride = withCancellation(
                base,
                new StoredRide.Cancellation(base.passengerId(), Role.PASSENGER, "motif fictif", RideStatus.ACCEPTEE, NOW));
        TransactionSynchronizationManager.initSynchronization();

        messages.statusChanged(
                transition(ride, RideStatus.ANNULEE, new RideStatusChanged.Actor(base.passengerId(), Role.PASSENGER)),
                ride);
        commit();

        JsonNode cancelledBy = json(driverView(ride, "RIDE_STATUS_CHANGED")).path("ride").path("cancellation")
                .path("cancelledBy");
        assertThat(cancelledBy.has("userId")).isFalse();
        assertThat(cancelledBy.path("role").asText()).isEqualTo("PASSENGER");
    }

    @Test
    void aCancellationByTheOperatorKeepsTheOperatorAccountInTheDriverRide() {
        StoredRide base = assigned(RideStatus.ACCEPTEE);
        StoredRide ride = withCancellation(
                base, new StoredRide.Cancellation(OPERATOR, Role.OPERATOR, "motif fictif", RideStatus.ACCEPTEE, NOW));
        TransactionSynchronizationManager.initSynchronization();

        messages.statusChanged(
                transition(ride, RideStatus.ANNULEE, new RideStatusChanged.Actor(OPERATOR, Role.OPERATOR)), ride);
        commit();

        JsonNode cancelledBy = json(driverView(ride, "RIDE_STATUS_CHANGED")).path("ride").path("cancellation")
                .path("cancelledBy");
        assertThat(cancelledBy.path("userId").asText()).isEqualTo(OPERATOR.toString());
    }

    @Test
    void thePaymentMessagesHaveADriverViewWithoutThePassengerAccount() {
        StoredRide base = assigned(RideStatus.TERMINEE);
        StoredRide ride = base.paid(PAYMENT, 500L, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentAwaited(ride);
        messages.paymentTimeout(ride, "FAILED");
        messages.paymentStatusChanged(ride, payment(ride, ride.passengerId(), "PASSENGER"));
        messages.paymentReceived(ride, payment(ride, ride.passengerId(), "PASSENGER"));
        commit();

        for (String type : List.of("PAYMENT_AWAITED", "PAYMENT_TIMEOUT", "PAYMENT_STATUS_CHANGED", "PAYMENT_RECEIVED")) {
            RealtimeMessage driver = driverView(ride, type);
            RealtimeMessage backOffice = sent(statusOf(ride), RealtimeAudience.BACK_OFFICE, type).get(0);
            assertThat(driver.messageId()).as(type).isEqualTo(backOffice.messageId());
            assertThat(json(driver).path("revision").asLong()).as(type).isEqualTo(ride.revision());
            assertThat(json(driver).path("ride").path("passenger").has("id")).as(type).isFalse();
            assertThat(driver.data().toString()).doesNotContain(ride.passengerId().toString());
        }
        JsonNode received = json(driverView(ride, "PAYMENT_RECEIVED"));
        assertThat(received.path("payment").path("recordedBy").has("userId")).isFalse();
        assertThat(received.path("payment").path("recordedBy").path("role").asText()).isEqualTo("PASSENGER");
        assertThat(received.path("receiptAvailable").asBoolean()).isTrue();
        // Jamais de motif d'écart ni de lien de paiement, quel que soit l'abonné.
        assertThat(received.path("payment").has("discrepancyReason")).isFalse();
        assertThat(received.path("payment").has("checkoutUrl")).isFalse();
    }

    @Test
    void theDriverWhoCashedTheRideKeepsHisOwnAccountInThePaymentReceived() {
        StoredRide ride = assigned(RideStatus.TERMINEE).paid(PAYMENT, 500L, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentReceived(ride, payment(ride, ride.driverId(), "DRIVER"));
        commit();

        JsonNode recordedBy = json(driverView(ride, "PAYMENT_RECEIVED")).path("payment").path("recordedBy");
        assertThat(recordedBy.path("userId").asText()).isEqualTo(ride.driverId().toString());
        assertThat(recordedBy.path("role").asText()).isEqualTo("DRIVER");
    }

    /** La vue du chauffeur ne part que sur le statut de la course, jamais sur les courses en direct du back-office. */
    @Test
    void theDriverViewIsNeverSentOnTheFleetDestination() {
        StoredRide ride = assigned(RideStatus.ACCEPTEE);
        TransactionSynchronizationManager.initSynchronization();

        messages.statusChanged(
                transition(ride, RideStatus.EN_COURSE, new RideStatusChanged.Actor(OPERATOR, Role.OPERATOR)), ride);
        commit();

        assertThat(sent("/topic/fleet/rides", RealtimeAudience.DRIVER, "RIDE_STATUS_CHANGED")).isEmpty();
        assertThat(sent("/topic/fleet/rides", RealtimeAudience.BACK_OFFICE, "RIDE_STATUS_CHANGED")).hasSize(1);
        assertThat(sent(statusOf(ride), RealtimeAudience.PASSENGER, "RIDE_STATUS_CHANGED")).hasSize(1);
    }

    /** Course sans chauffeur ou sans véhicule : personne à qui remettre la vue du chauffeur. */
    @Test
    void noDriverViewIsBuiltForARideWithoutDriverOrVehicle() {
        StoredRide noVehicle = DriverPositionRulesTests.ride(RideStatus.ACCEPTEE, null, SHIFT, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.updated(noVehicle, List.of("dropoff"));
        commit();

        assertThat(sent(statusOf(noVehicle), RealtimeAudience.DRIVER, "RIDE_UPDATED")).isEmpty();
        assertThat(sent(statusOf(noVehicle), RealtimeAudience.BACK_OFFICE, "RIDE_UPDATED")).hasSize(1);
    }

    @Test
    void nothingIsPushedToTheDriverWhenTheTransactionIsRolledBack() {
        StoredRide ride = assigned(RideStatus.ACCEPTEE);
        TransactionSynchronizationManager.initSynchronization();

        messages.updated(ride, List.of("dropoff"));
        var synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        synchronizations.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class), anyMap());
    }
}
