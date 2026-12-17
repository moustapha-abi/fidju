package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mockito;
import org.mockito.invocation.Invocation;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.account.Role;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;
import sn.fidju.ride.RideRepository.StoredRideEvent;
import sn.fidju.ride.RideViews.RideEventView;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.ride.RideViews.VehicleSummary;
import sn.fidju.shared.RealtimeAudience;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.shared.TestRealtimePublishers;

/**
 * Motif d'annulation du chauffeur ou de l'opérateur, absent de la vue du passager (ADR 0084, décision 3 ; contrat
 * 3.25.0 ; L1-RID-04, issue #696, partie 2), sans serveur : règle du lecteur, vue {@code Ride} (détail, liste, réponses
 * des opérations, qui la construisent toutes par {@link RideView#of}), vue {@code RideEvent} et messages de
 * {@code /topic/rides/{rideId}/status}. Dans chaque cas, les deux sens : le passager masqué, le chauffeur et le
 * back-office inchangés. Motifs et identifiants fictifs.
 */
class PassengerCancellationReasonViewTests {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000009b1");
    private static final UUID OPERATOR = UUID.fromString("0190d0a0-0000-7000-8000-0000000009c1");
    private static final String REASON = "Motif fictif saisi par l'auteur de l'annulation";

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

    // ---------------------------------------------------------------- règle du lecteur

    @Test
    void onlyThePassengerViewHidesTheReasonOfAnotherAuthor() {
        RideReader passenger = RideReader.passengerOf(UUID.randomUUID());

        assertThat(passenger.hidesCancellationReasonOf("DRIVER")).isTrue();
        assertThat(passenger.hidesCancellationReasonOf("OPERATOR")).isTrue();
        assertThat(passenger.hidesCancellationReasonOf("SYSTEM")).isTrue();
        assertThat(passenger.hidesCancellationReasonOf("PASSENGER")).isFalse();
        for (Set<Role> roles : List.of(
                Set.of(Role.DRIVER),
                Set.of(Role.OPERATOR),
                Set.of(Role.FLEET_MANAGER),
                Set.of(Role.SUPPORT),
                // Un jeton qui cumule PASSENGER et un autre rôle n'est pas la vue du passager (isPassengerOnly).
                Set.of(Role.PASSENGER, Role.DRIVER),
                Set.of(Role.PASSENGER, Role.OPERATOR))) {
            RideReader reader = new RideReader(UUID.randomUUID(), roles, VEHICLE);
            assertThat(reader.hidesCancellationReasonOf("DRIVER")).as(roles.toString()).isFalse();
            assertThat(reader.hidesCancellationReasonOf("OPERATOR")).as(roles.toString()).isFalse();
        }
    }

    // ---------------------------------------------------------------- vue Ride (détail, liste, opérations)

    @ParameterizedTest(name = "annulation par {0}")
    @EnumSource(value = Role.class, names = {"DRIVER", "OPERATOR"})
    void thePassengerRideHasNoReasonKeyWhenTheDriverOrTheOperatorCancelled(Role author) {
        StoredRide ride = cancelledBy(author, REASON);

        JsonNode cancellation = json(RideView.of(ride, vehicle(), RideReader.passengerOf(ride.passengerId())))
                .path("cancellation");

        assertThat(cancellation.has("reason")).as("clé reason").isFalse();
        assertThat(cancellation.path("cancelledBy").path("role").asText()).isEqualTo(author.name());
        assertThat(cancellation.path("fromStatus").asText()).isEqualTo("ACCEPTEE");
        assertThat(cancellation.path("cancelledAt").asText()).isEqualTo(NOW.toString());
        assertThat(cancellation.toString()).doesNotContain(REASON);
    }

    @ParameterizedTest(name = "annulation par {0}")
    @EnumSource(value = Role.class, names = {"DRIVER", "OPERATOR"})
    void theDriverAndTheBackOfficeStillReadTheReason(Role author) {
        StoredRide ride = cancelledBy(author, REASON);

        for (RideReader reader : List.of(
                RideReader.driverOf(ride.driverId(), ride.vehicleId()),
                new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR)),
                new RideReader(UUID.randomUUID(), Set.of(Role.FLEET_MANAGER)),
                new RideReader(UUID.randomUUID(), Set.of(Role.SUPPORT)),
                RideReader.FLEET_RIDES_AUDIENCE)) {
            JsonNode cancellation = json(RideView.of(ride, vehicle(), reader)).path("cancellation");
            assertThat(cancellation.path("reason").asText()).as(reader.roles().toString()).isEqualTo(REASON);
        }
    }

    @Test
    void thePassengerReadsHisOwnReason() {
        StoredRide ride = cancelledBy(Role.PASSENGER, REASON);

        JsonNode cancellation = json(RideView.of(ride, vehicle(), RideReader.passengerOf(ride.passengerId())))
                .path("cancellation");

        assertThat(cancellation.path("reason").asText()).isEqualTo(REASON);
        assertThat(cancellation.path("cancelledBy").path("role").asText()).isEqualTo("PASSENGER");
    }

    // ---------------------------------------------------------------- vue RideEvent (journal)

    @ParameterizedTest(name = "annulation par {0}")
    @EnumSource(value = Role.class, names = {"DRIVER", "OPERATOR"})
    void theJournalOfThePassengerHasANullReasonWhenTheDriverOrTheOperatorCancelled(Role author) {
        StoredRide ride = cancelledBy(author, REASON);
        StoredRideEvent event = cancelEvent(ride, author);

        RideEventView view = RideEventView.of(event, ride, RideReader.passengerOf(ride.passengerId()));

        assertThat(view.reason()).isNull();
        assertThat(view.actor().role()).isEqualTo(author.name());
        assertThat(view.fromStatus()).isEqualTo(RideStatus.ACCEPTEE);
        assertThat(view.toStatus()).isEqualTo(RideStatus.ANNULEE);
        assertThat(view.occurredAt()).isEqualTo(NOW);
        // Clé présente, valeur nulle : le schéma la rend nullable, et l'écart au contrat 3.25.0 est un null.
        JsonNode written = mapper.valueToTree(view);
        assertThat(written.has("reason")).isTrue();
        assertThat(written.get("reason").isNull()).isTrue();
    }

    @ParameterizedTest(name = "annulation par {0}")
    @EnumSource(value = Role.class, names = {"DRIVER", "OPERATOR"})
    void theJournalOfTheDriverAndTheBackOfficeStillHasTheReason(Role author) {
        StoredRide ride = cancelledBy(author, REASON);
        StoredRideEvent event = cancelEvent(ride, author);

        for (RideReader reader : List.of(
                RideReader.driverOf(ride.driverId(), ride.vehicleId()),
                new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR)),
                new RideReader(UUID.randomUUID(), Set.of(Role.SUPPORT)))) {
            assertThat(RideEventView.of(event, ride, reader).reason()).as(reader.roles().toString()).isEqualTo(REASON);
        }
    }

    @Test
    void thePassengerJournalKeepsHisOwnReason() {
        StoredRide ride = cancelledBy(Role.PASSENGER, REASON);
        StoredRideEvent event = cancelEvent(ride, Role.PASSENGER);

        assertThat(RideEventView.of(event, ride, RideReader.passengerOf(ride.passengerId())).reason())
                .isEqualTo(REASON);
    }

    // ---------------------------------------------------------------- messages temps réel

    /** Messages de transition et de mise à jour : la vue du passager n'a pas le motif, les autres l'ont. */
    @ParameterizedTest(name = "annulation par {0}")
    @EnumSource(value = Role.class, names = {"DRIVER", "OPERATOR"})
    void everyMessageOfTheStatusTopicHidesTheReasonFromThePassengerOnly(Role author) {
        StoredRide ride = cancelledBy(author, REASON);
        TransactionSynchronizationManager.initSynchronization();

        UUID authorAccount = author == Role.DRIVER ? ride.driverId() : OPERATOR;
        messages.statusChanged(transition(ride, new RideStatusChanged.Actor(authorAccount, author)), ride);
        messages.updated(ride, List.of("dropoff"));
        commit();

        for (String type : List.of("RIDE_STATUS_CHANGED", "RIDE_UPDATED")) {
            RealtimeMessage passenger = single(ride, RealtimeAudience.PASSENGER, type);
            JsonNode cancellation = json(passenger).path("ride").path("cancellation");
            assertThat(cancellation.has("reason")).as(type).isFalse();
            assertThat(cancellation.path("cancelledBy").path("role").asText()).as(type).isEqualTo(author.name());
            assertThat(passenger.data().toString()).as(type).doesNotContain(REASON);
            assertThat(mapper.valueToTree(passenger.data()).toString()).as(type).doesNotContain(REASON);

            for (RealtimeAudience audience : List.of(RealtimeAudience.DRIVER, RealtimeAudience.BACK_OFFICE)) {
                JsonNode other = json(single(ride, audience, type)).path("ride").path("cancellation");
                assertThat(other.path("reason").asText()).as(type + " " + audience).isEqualTo(REASON);
            }
        }
        // Le rôle de l'auteur de la transition reste rendu au passager.
        assertThat(json(single(ride, RealtimeAudience.PASSENGER, "RIDE_STATUS_CHANGED")).path("actor").path("role")
                        .asText())
                .isEqualTo(author.name());
    }

    @Test
    void thePaymentCycleMessagesOfACancelledRideHideTheReasonFromThePassengerToo() {
        StoredRide ride = cancelledBy(Role.OPERATOR, REASON);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentAwaited(ride);
        messages.paymentTimeout(ride, null);
        commit();

        for (String type : List.of("PAYMENT_AWAITED", "PAYMENT_TIMEOUT")) {
            assertThat(json(single(ride, RealtimeAudience.PASSENGER, type)).path("ride").path("cancellation").has("reason"))
                    .as(type)
                    .isFalse();
            assertThat(json(single(ride, RealtimeAudience.BACK_OFFICE, type)).path("ride").path("cancellation")
                            .path("reason").asText())
                    .as(type)
                    .isEqualTo(REASON);
        }
    }

    @Test
    void thePaymentReceivedAndStatusChangedMessagesHideTheReasonFromThePassengerToo() {
        StoredRide ride = cancelledBy(Role.DRIVER, REASON);
        RidePaymentUpdates.PaymentMessage payment = new RidePaymentUpdates.PaymentMessage(
                UUID.fromString("0190d0a0-0000-7000-8000-0000000007d4"),
                ride.id(),
                "WAVE",
                "ONLINE_CHECKOUT",
                "CANCELLED",
                2L,
                500L,
                500L,
                500L,
                0L,
                0L,
                null,
                null,
                null,
                null,
                null,
                null,
                NOW,
                null);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentReceived(ride, payment);
        messages.paymentStatusChanged(ride, payment);
        commit();

        for (String type : List.of("PAYMENT_RECEIVED", "PAYMENT_STATUS_CHANGED")) {
            assertThat(json(single(ride, RealtimeAudience.PASSENGER, type)).path("ride").path("cancellation").has("reason"))
                    .as(type)
                    .isFalse();
            assertThat(json(single(ride, RealtimeAudience.BACK_OFFICE, type)).path("ride").path("cancellation")
                            .path("reason").asText())
                    .as(type)
                    .isEqualTo(REASON);
        }
    }

    @Test
    void aPassengerWhoCancelledReceivesHisOwnReasonInTheMessages() {
        StoredRide ride = cancelledBy(Role.PASSENGER, REASON);
        TransactionSynchronizationManager.initSynchronization();

        messages.statusChanged(transition(ride, new RideStatusChanged.Actor(ride.passengerId(), Role.PASSENGER)), ride);
        commit();

        assertThat(json(single(ride, RealtimeAudience.PASSENGER, "RIDE_STATUS_CHANGED"))
                        .path("ride").path("cancellation").path("reason").asText())
                .isEqualTo(REASON);
    }

    // ---------------------------------------------------------------- outils

    private VehicleSummary vehicle() {
        return VehicleSummary.of(vehicleOf());
    }

    private Vehicle vehicleOf() {
        Vehicle vehicle = new Vehicle(VEHICLE, "ZG-801", "8", "Modèle fictif", 3, 0, VehicleStatus.ACTIVE, null, NOW);
        when(fleet.getVehicle(VEHICLE)).thenReturn(vehicle);
        return vehicle;
    }

    /** Course de l'app attribuée, annulée depuis {@code ACCEPTEE} par {@code author} avec {@code reason}. */
    private StoredRide cancelledBy(Role author, String reason) {
        vehicleOf();
        StoredRide base = DriverPositionRulesTests.ride(RideStatus.ACCEPTEE, VEHICLE, SHIFT, NOW);
        UUID authorAccount = switch (author) {
            case PASSENGER -> base.passengerId();
            case DRIVER -> base.driverId();
            default -> OPERATOR;
        };
        return new StoredRide(
                base.id(), base.origin(), RideStatus.ANNULEE, 4L, 4L, base.driverId(), base.vehicleId(), base.shiftId(),
                base.pickup(), base.dropoff(), base.fareId(), base.announcedPriceXof(), base.discountXof(),
                base.amountDueXof(), base.paymentMethod(), base.customer(), base.priceEstimateId(), base.driverNote(),
                base.createdAt(), base.acceptedAt(), base.arrivedAt(), base.startedAt(), base.completedAt(),
                new StoredRide.Cancellation(authorAccount, author, reason, RideStatus.ACCEPTEE, NOW), null,
                base.passengerId());
    }

    private static StoredRideEvent cancelEvent(StoredRide ride, Role author) {
        UUID account = ride.cancellation().byUserId();
        return new StoredRideEvent(
                UUID.randomUUID(), ride.id(), 4L, RideStatus.ACCEPTEE, RideStatus.ANNULEE, account, author.name(), NOW,
                NOW);
    }

    private static RideStatusChanged transition(StoredRide ride, RideStatusChanged.Actor actor) {
        return new RideStatusChanged(
                ride.id(), ride.version(), ride.revision(), ride.origin(), RideStatus.ACCEPTEE, RideStatus.ANNULEE,
                actor, ride.passengerId(), ride.driverId(), ride.vehicleId(), ride.shiftId(), NOW);
    }

    private JsonNode json(RideView view) {
        return mapper.valueToTree(view);
    }

    private JsonNode json(RealtimeMessage message) {
        return mapper.valueToTree(message.data());
    }

    private void commit() {
        var synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        synchronizations.forEach(TransactionSynchronization::afterCommit);
    }

    /** Le message de {@code type} remis à la catégorie sur le statut de la course : un seul. */
    private RealtimeMessage single(StoredRide ride, RealtimeAudience audience, String type) {
        String destination = "/topic/rides/" + ride.id() + "/status";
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
        assertThat(found).as(type + " " + audience).hasSize(1);
        return found.get(0);
    }
}
