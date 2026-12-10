package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static sn.fidju.ride.DriverPositionRulesTests.ride;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.mockito.invocation.Invocation;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.account.Role;
import sn.fidju.fleet.FleetService;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;
import sn.fidju.shared.RealtimeAudience;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.shared.TestRealtimePublishers;

/**
 * Destinations des messages de course ({@code docs/api/websocket.md}, sections 3.2 et 3.4), sans serveur ni base : le
 * vrai {@code RealtimePublisher} envoie au courtier simulé après la fin de la transaction, jouée à la main. Un
 * message de course part une seule fois, avec le même {@code messageId}, sur {@code /topic/fleet/rides} et sur
 * {@code /topic/rides/{rideId}/status}. Données fictives.
 */
class RideRealtimeMessagesTests {

    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000007b1");
    private static final String LABEL_PICKUP = "Départ fictif Marché Test";
    private static final String LABEL_DROPOFF = "Arrivée fictive Hôpital Test";
    private static final String CUSTOMER_NAME = "Cliente Fictive Awa";
    private static final String CUSTOMER_PHONE = "+221700000099";
    private static final UUID ACTOR = UUID.fromString("0190d0a0-0000-7000-8000-0000000007c2");

    private final SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
    private final RideRealtimeMessages messages = new RideRealtimeMessages(
            TestRealtimePublishers.of(messaging, Clock.fixed(NOW, ZoneOffset.UTC)),
            mock(FleetService.class),
            mock(RideDrivers.class),
            mapper());

    /** Même configuration que l'{@code ObjectMapper} de Spring Boot : dates en texte ISO 8601, clés nulles écrites. */
    static com.fasterxml.jackson.databind.ObjectMapper mapper() {
        return com.fasterxml.jackson.databind.json.JsonMapper.builder()
                .findAndAddModules()
                .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
    }

    @AfterEach
    void closeSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aTransitionIsPushedAfterTheCommitOnTheFleetAndOnTheRideStatusWithTheSameMessage() {
        StoredRide ride = ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.statusChanged(transition(ride), ride);
        verify(messaging, never()).convertAndSend(anyString(), any(Object.class), anyMap());
        complete(true);

        String statusDestination = "/topic/rides/" + ride.id() + "/status";
        assertThat(RideRealtimeMessages.statusDestination(ride.id())).isEqualTo(statusDestination);
        ArgumentCaptor<Object> onFleet = ArgumentCaptor.forClass(Object.class);
        verify(messaging).convertAndSend(eq("/topic/fleet/rides"), onFleet.capture(), anyMap());
        Object onStatusValue = sent(statusDestination, RealtimeAudience.BACK_OFFICE);
        RealtimeMessage fleet = (RealtimeMessage) onFleet.getValue();
        RealtimeMessage status = (RealtimeMessage) onStatusValue;
        assertThat(status.type()).isEqualTo("RIDE_STATUS_CHANGED");
        assertThat(status).isEqualTo(fleet);
        assertThat(status.messageId()).isEqualTo(fleet.messageId());
        RideRealtimeMessages.RideStatusChangedData data = (RideRealtimeMessages.RideStatusChangedData) status.data();
        assertThat(data.fromStatus()).isEqualTo(RideStatus.SUR_PLACE);
        assertThat(data.toStatus()).isEqualTo(RideStatus.EN_COURSE);
        assertThat(data.actor().userId()).isEqualTo(ACTOR);
        assertThat(data.actor().role()).isEqualTo("DRIVER");
        assertThat(data.ride().status()).isEqualTo(RideStatus.EN_COURSE);
        assertThat(data.ride().revision()).isEqualTo(data.revision());
    }

    @Test
    void nothingIsPushedWhenTheTransactionIsRolledBack() {
        StoredRide ride = ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.statusChanged(transition(ride), ride);
        messages.updated(ride, List.of("dropoff"));
        complete(false);

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class), anyMap());
    }

    @Test
    void aChangeOutsideTheStatusIsPushedAsARideUpdatedOnBothDestinationsWithTheSameMessage() {
        StoredRide ride = ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.updated(ride, List.of("dropoff"));
        complete(true);

        ArgumentCaptor<Object> onFleet = ArgumentCaptor.forClass(Object.class);
        verify(messaging).convertAndSend(eq("/topic/fleet/rides"), onFleet.capture(), anyMap());
        Object onStatusValue = sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.BACK_OFFICE);
        RealtimeMessage status = (RealtimeMessage) onStatusValue;
        assertThat(status.type()).isEqualTo("RIDE_UPDATED");
        assertThat(status).isEqualTo(onFleet.getValue());
        RideRealtimeMessages.RideUpdatedData data = (RideRealtimeMessages.RideUpdatedData) status.data();
        assertThat(data.changes()).containsExactly("dropoff");
        assertThat(data.revision()).isEqualTo(ride.revision());
    }

    @Test
    void aPaymentAwaitedIsPushedAfterTheCommitOnTheRideStatusOnlyWithTheRideAtTerminee() {
        Instant deadline = NOW.plusSeconds(600);
        StoredRide ride = terminated(PaymentMethod.WAVE, 500L, 100L, 400L, deadline);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentAwaited(ride);
        verify(messaging, never()).convertAndSend(anyString(), any(Object.class), anyMap());
        complete(true);

        Object onStatusValue = sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.BACK_OFFICE);
        verify(messaging, never()).convertAndSend(eq("/topic/fleet/rides"), any(Object.class), anyMap());
        RealtimeMessage message = (RealtimeMessage) onStatusValue;
        assertThat(message.type()).isEqualTo("PAYMENT_AWAITED");
        RideRealtimeMessages.PaymentAwaitedData data = (RideRealtimeMessages.PaymentAwaitedData) message.data();
        assertThat(data.rideId()).isEqualTo(ride.id());
        assertThat(data.revision()).isEqualTo(ride.revision());
        assertThat(data.paymentMethod()).isEqualTo("WAVE");
        assertThat(data.announcedPriceXof()).isEqualTo(500L);
        assertThat(data.discountXof()).isEqualTo(100L);
        assertThat(data.amountDueXof()).isEqualTo(400L);
        assertThat(data.deadlineAt()).isEqualTo(deadline);
        assertThat(data.ride().status()).isEqualTo(RideStatus.TERMINEE);
        assertThat(data.ride().revision()).isEqualTo(data.revision());
        assertThat(data.ride().mobilePaymentDeadlineAt()).isEqualTo(deadline);
    }

    @Test
    void aCashRideHasNoDeadlineInItsPaymentAwaited() {
        StoredRide ride = terminated(PaymentMethod.CASH, 500L, 0L, 500L, null);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentAwaited(ride);
        complete(true);

        Object onStatusValue = sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.BACK_OFFICE);
        RideRealtimeMessages.PaymentAwaitedData data =
                (RideRealtimeMessages.PaymentAwaitedData) ((RealtimeMessage) onStatusValue).data();
        assertThat(data.paymentMethod()).isEqualTo("CASH");
        assertThat(data.deadlineAt()).isNull();
        assertThat(data.amountDueXof()).isEqualTo(500L);
    }

    @Test
    void aMobileRideWithoutDeadlineHasANullDeadlineInItsPaymentAwaited() {
        StoredRide ride = terminated(PaymentMethod.WAVE, 500L, 0L, 500L, null);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentAwaited(ride);
        complete(true);

        Object onStatusValue = sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.BACK_OFFICE);
        RideRealtimeMessages.PaymentAwaitedData data =
                (RideRealtimeMessages.PaymentAwaitedData) ((RealtimeMessage) onStatusValue).data();
        assertThat(data.deadlineAt()).isNull();
    }

    @Test
    void nothingIsPushedForAPaymentAwaitedWhenTheTransactionIsRolledBack() {
        StoredRide ride = terminated(PaymentMethod.WAVE, 500L, 0L, 500L, NOW.plusSeconds(600));
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentAwaited(ride);
        complete(false);

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class), anyMap());
    }

    @Test
    void aPaymentReceivedIsPushedAfterTheCommitOnTheRideStatusOnlyWithThePaidRide() {
        StoredRide ride = paid(PaymentMethod.CASH);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentReceived(ride, cashPayment(ride));
        verify(messaging, never()).convertAndSend(anyString(), any(Object.class), anyMap());
        complete(true);

        Object onStatusValue = sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.BACK_OFFICE);
        verify(messaging, never()).convertAndSend(eq("/topic/fleet/rides"), any(Object.class), anyMap());
        RealtimeMessage message = (RealtimeMessage) onStatusValue;
        assertThat(message.type()).isEqualTo("PAYMENT_RECEIVED");
        RideRealtimeMessages.PaymentReceivedData data = (RideRealtimeMessages.PaymentReceivedData) message.data();
        assertThat(data.rideId()).isEqualTo(ride.id());
        assertThat(data.revision()).isEqualTo(ride.revision());
        assertThat(data.receiptAvailable()).isTrue();
        assertThat(data.payment().method()).isEqualTo("CASH");
        assertThat(data.payment().status()).isEqualTo("SUCCEEDED");
        assertThat(data.payment().revision()).isEqualTo(1L);
        assertThat(data.ride().status()).isEqualTo(RideStatus.PAYEE);
        assertThat(data.ride().revision()).isEqualTo(data.revision());
        assertThat(data.ride().paymentStatus()).isEqualTo("SUCCEEDED");
        assertThat(data.ride().finalPriceXof()).isEqualTo(500L);
        assertThat(data.ride().paidAt()).isEqualTo(NOW);
    }

    @Test
    void aPaymentReceivedCarriesNeitherTheDiscrepancyReasonNorACheckoutUrl() throws Exception {
        StoredRide ride = paid(PaymentMethod.CASH);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentReceived(ride, cashPayment(ride));
        complete(true);

        Object onStatusValue = sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.BACK_OFFICE);
        String json = new com.fasterxml.jackson.databind.ObjectMapper()
                .findAndRegisterModules()
                .writeValueAsString(((RealtimeMessage) onStatusValue).data());
        assertThat(json).doesNotContain("discrepancyReason").doesNotContain("checkoutUrl");
        assertThat(json).contains("\"receiptAvailable\":true").contains("\"providerReference\":null");
    }

    /** Paiement Wave en ligne annulé par un encaissement ou une déclaration, dans sa forme du sujet de la course. */
    private static RidePaymentUpdates.PaymentMessage cancelledWavePayment(StoredRide ride) {
        return new RidePaymentUpdates.PaymentMessage(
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
                new RidePaymentUpdates.PaymentMessage.Author(ACTOR, "PASSENGER", null),
                null,
                null,
                NOW,
                null);
    }

    @Test
    void aPaymentStatusChangedIsPushedOnTheRideStatusOnlyWithTheRevisionOfThePaidRide() {
        StoredRide ride = paid(PaymentMethod.WAVE);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentStatusChanged(ride, cancelledWavePayment(ride));
        verify(messaging, never()).convertAndSend(anyString(), any(Object.class), anyMap());
        complete(true);

        Object onStatusValue = sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.BACK_OFFICE);
        verify(messaging, never()).convertAndSend(eq("/topic/fleet/rides"), any(Object.class), anyMap());
        RealtimeMessage message = (RealtimeMessage) onStatusValue;
        assertThat(message.type()).isEqualTo("PAYMENT_STATUS_CHANGED");
        RideRealtimeMessages.PaymentStatusChangedData data = (RideRealtimeMessages.PaymentStatusChangedData) message.data();
        assertThat(data.rideId()).isEqualTo(ride.id());
        assertThat(data.revision()).isEqualTo(ride.revision());
        assertThat(data.payment().status()).isEqualTo("CANCELLED");
        assertThat(data.payment().revision()).isEqualTo(2L);
        assertThat(data.ride().status()).isEqualTo(RideStatus.PAYEE);
        assertThat(data.ride().revision()).isEqualTo(data.revision());
    }

    @Test
    void thePassengerViewOfAPaymentStatusChangedDropsTheAuthorAccountButKeepsItsRole() throws Exception {
        StoredRide ride = paid(PaymentMethod.WAVE);
        TransactionSynchronizationManager.initSynchronization();
        RidePaymentUpdates.PaymentMessage cancelled = cancelledWavePayment(ride);
        RidePaymentUpdates.PaymentMessage withDriverAuthor = new RidePaymentUpdates.PaymentMessage(
                cancelled.id(),
                cancelled.rideId(),
                cancelled.method(),
                cancelled.channel(),
                cancelled.status(),
                cancelled.revision(),
                cancelled.amountXof(),
                cancelled.announcedPriceXof(),
                cancelled.amountDueXof(),
                cancelled.refundedAmountXof(),
                cancelled.pendingRefundAmountXof(),
                cancelled.providerReference(),
                cancelled.expiresAt(),
                cancelled.failureReason(),
                new RidePaymentUpdates.PaymentMessage.Author(ACTOR, "DRIVER", "Chauffeur fictif"),
                cancelled.vehicle(),
                cancelled.declaredAt(),
                cancelled.createdAt(),
                cancelled.completedAt());

        messages.paymentStatusChanged(ride, withDriverAuthor);
        complete(true);

        RealtimeMessage forPassenger = (RealtimeMessage) sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.PASSENGER);
        RideRealtimeMessages.PaymentStatusChangedData passengerData =
                (RideRealtimeMessages.PaymentStatusChangedData) forPassenger.data();
        assertThat(passengerData.payment().recordedBy().userId()).isNull();
        assertThat(passengerData.payment().recordedBy().role()).isEqualTo("DRIVER");
        String passengerJson = new com.fasterxml.jackson.databind.ObjectMapper()
                .findAndRegisterModules()
                .writeValueAsString(passengerData);
        assertThat(passengerJson)
                .doesNotContain(ACTOR.toString())
                .doesNotContain("checkoutUrl")
                .doesNotContain("discrepancyReason");

        RealtimeMessage forBackOffice = (RealtimeMessage) sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.BACK_OFFICE);
        assertThat(((RideRealtimeMessages.PaymentStatusChangedData) forBackOffice.data())
                        .payment()
                        .recordedBy()
                        .userId())
                .isEqualTo(ACTOR);
    }

    @Test
    void nothingIsPushedForAPaymentStatusChangedWhenTheTransactionIsRolledBack() {
        StoredRide ride = paid(PaymentMethod.WAVE);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentStatusChanged(ride, cancelledWavePayment(ride));
        complete(false);

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class), anyMap());
    }

    @Test
    void nothingIsPushedForAPaymentReceivedWhenTheTransactionIsRolledBack() {
        StoredRide ride = paid(PaymentMethod.WAVE);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentReceived(ride, cashPayment(ride));
        complete(false);

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class), anyMap());
    }

    @Test
    void thePaymentHandedToTheRideModuleLogsNoProviderReferenceFailureReasonOrAccount() {
        StoredRide ride = paid(PaymentMethod.CASH);
        RidePaymentUpdates.PaymentMessage full = new RidePaymentUpdates.PaymentMessage(
                UUID.fromString("0190d0a0-0000-7000-8000-0000000007d3"), ride.id(), "WAVE", "ONLINE_CHECKOUT",
                "SUCCEEDED", 2L, 500L, 500L, 500L, 0L, 0L, "REF-FICTIVE-FOURNISSEUR", null, "RAISON-FICTIVE-ECHEC",
                new RidePaymentUpdates.PaymentMessage.Author(ACTOR, "DRIVER", "NOM-FICTIF"), null, null, NOW, NOW);
        RidePaymentUpdates.SucceededPayment succeeded =
                new RidePaymentUpdates.SucceededPayment(full.id(), 500L, ACTOR, NOW, full);

        String logged = full + " " + full.recordedBy() + " " + succeeded;

        assertThat(logged)
                .contains("amountXof=500")
                .contains("revision=2")
                .contains("role=DRIVER")
                .doesNotContain("providerReference")
                .doesNotContain("REF-FICTIVE-FOURNISSEUR")
                .doesNotContain("failureReason")
                .doesNotContain("RAISON-FICTIVE-ECHEC")
                .doesNotContain("userId")
                .doesNotContain(ACTOR.toString())
                .doesNotContain("NOM-FICTIF");
    }

    @Test
    void thePaymentReceivedLogsNeitherPlacesNorCustomer() {
        StoredRide ride = paid(PaymentMethod.CASH);
        TransactionSynchronizationManager.initSynchronization();
        messages.paymentReceived(ride, cashPayment(ride));
        complete(true);

        Object onStatusValue = sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.BACK_OFFICE);
        String logged = ((RealtimeMessage) onStatusValue).data().toString();
        assertThat(logged).contains("amountXof=500").doesNotContain(CUSTOMER_PHONE).doesNotContain(CUSTOMER_NAME);
    }

    @Test
    void thePaymentAwaitedLogsNeitherPlacesNorCustomer() {
        StoredRide base = terminated(PaymentMethod.WAVE, 500L, 0L, 500L, NOW.plusSeconds(600));
        StoredRide ride = new StoredRide(
                base.id(), base.origin(), base.status(), base.version(), base.revision(), base.driverId(),
                base.vehicleId(), base.shiftId(),
                new Place(new GeoPoint(12.5600, -16.2700), LABEL_PICKUP, null),
                new Place(new GeoPoint(12.5750, -16.2800), LABEL_DROPOFF, null), base.fareId(),
                base.announcedPriceXof(), base.discountXof(), base.amountDueXof(), base.paymentMethod(),
                new Customer(PhoneNumber.of(CUSTOMER_PHONE), CUSTOMER_NAME, Language.FR), base.priceEstimateId(),
                base.driverNote(), base.createdAt(), base.acceptedAt(), base.arrivedAt(), base.startedAt(),
                base.completedAt(), null, null, base.passengerId(), base.mobilePaymentDeadlineAt(), null);
        TransactionSynchronizationManager.initSynchronization();
        messages.paymentAwaited(ride);
        complete(true);

        Object onStatusValue = sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.BACK_OFFICE);
        RealtimeMessage message = (RealtimeMessage) onStatusValue;
        String logged = message.data().toString() + " " + message;
        assertThat(logged).contains("amountDueXof=500");
        assertThat(logged)
                .doesNotContain(LABEL_PICKUP)
                .doesNotContain(LABEL_DROPOFF)
                .doesNotContain(CUSTOMER_NAME)
                .doesNotContain(CUSTOMER_PHONE)
                .doesNotContain("12.56")
                .doesNotContain("-16.27");
    }

    // ------------------------------------------------------------ vue du passager (websocket.md, section 3.4)

    @Test
    void aTransitionIsPushedToThePassengerOnTheRideStatusOnlyWithTheSameMessageButHisOwnView() {
        StoredRide ride = ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.statusChanged(transition(ride), ride);
        complete(true);

        String statusDestination = "/topic/rides/" + ride.id() + "/status";
        RealtimeMessage backOffice = (RealtimeMessage) sent(statusDestination, RealtimeAudience.BACK_OFFICE);
        RealtimeMessage passenger = (RealtimeMessage) sent(statusDestination, RealtimeAudience.PASSENGER);
        // Rien sur la destination du back-office pour la vue du passager.
        assertThat(sentOn("/topic/fleet/rides")).hasSize(1);
        assertThat(sentOn("/topic/fleet/rides").get(0)).isEqualTo(backOffice);

        assertThat(passenger.type()).isEqualTo(backOffice.type()).isEqualTo("RIDE_STATUS_CHANGED");
        assertThat(passenger.messageId()).isEqualTo(backOffice.messageId());
        assertThat(passenger.sentAt()).isEqualTo(backOffice.sentAt());
        RideRealtimeMessages.RideStatusChangedData boData =
                (RideRealtimeMessages.RideStatusChangedData) backOffice.data();
        RideRealtimeMessages.RideStatusChangedData paData =
                (RideRealtimeMessages.RideStatusChangedData) passenger.data();
        assertThat(paData.revision()).isEqualTo(boData.revision());
        assertThat(paData.version()).isEqualTo(boData.version());
        assertThat(paData.toStatus()).isEqualTo(RideStatus.EN_COURSE);
        assertThat(paData.ride().revision()).isEqualTo(paData.revision());
        // Le back-office voit le compte auteur et le service ; le passager, le rôle seulement et pas le service.
        assertThat(boData.actor().userId()).isEqualTo(ACTOR);
        assertThat(paData.actor().userId()).isNull();
        assertThat(paData.actor().role()).isEqualTo("DRIVER");
        assertThat(boData.ride().shiftId()).isEqualTo(SHIFT);
        assertThat(paData.ride().shiftId()).isNull();
        // Son propre compte, jamais de numéro ni de nom d'un tiers, et pas de chauffeur (comme getRide).
        assertThat(paData.ride().passenger().id()).isEqualTo(ride.passengerId());
        assertThat(paData.ride().passenger().phoneNumber()).isNull();
        assertThat(paData.ride().driver()).isNull();
    }

    /** La vue du passager est la vue que {@code getRide} sert au passager : même construction. */
    @Test
    void thePassengerViewIsTheOneGetRideServesToThePassenger() {
        StoredRide ride = ride(RideStatus.ACCEPTEE, null, SHIFT, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.updated(ride, List.of("dropoff"));
        complete(true);

        RealtimeMessage passenger =
                (RealtimeMessage) sent("/topic/rides/" + ride.id() + "/status", RealtimeAudience.PASSENGER);
        RideRealtimeMessages.RideUpdatedData data = (RideRealtimeMessages.RideUpdatedData) passenger.data();
        assertThat(passenger.type()).isEqualTo("RIDE_UPDATED");
        assertThat(data.ride()).isEqualTo(RideViews.RideView.of(ride, null, RideReader.passengerOf(ride.passengerId())));
        assertThat(data.changes()).containsExactly("dropoff");
    }

    @Test
    void aRideWithoutPassengerAccountGetsNoPassengerView() {
        StoredRide base = ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        StoredRide hailed = new StoredRide(
                base.id(), RideOrigin.HELEE, base.status(), base.version(), base.revision(), base.driverId(),
                base.vehicleId(), base.shiftId(), base.pickup(), base.dropoff(), base.fareId(),
                base.announcedPriceXof(), base.discountXof(), base.amountDueXof(), base.paymentMethod(),
                base.customer(), base.priceEstimateId(), base.driverNote(), base.createdAt(), base.acceptedAt(),
                base.arrivedAt(), base.startedAt(), base.completedAt(), null, null);
        TransactionSynchronizationManager.initSynchronization();

        messages.updated(hailed, List.of("dropoff"));
        complete(true);

        String statusDestination = "/topic/rides/" + hailed.id() + "/status";
        assertThat(sentOn(statusDestination)).hasSize(1);
        sent(statusDestination, RealtimeAudience.BACK_OFFICE);
    }

    @Test
    void aPaymentAwaitedAndAPaymentTimeoutAreEachPushedInBothViewsOnTheRideStatusOnly() {
        StoredRide ride = terminated(PaymentMethod.WAVE, 500L, 0L, 500L, NOW.plusSeconds(600));
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentAwaited(ride);
        messages.paymentTimeout(ride, "FAILED");
        complete(true);

        String statusDestination = "/topic/rides/" + ride.id() + "/status";
        assertThat(sentOn("/topic/fleet/rides")).hasSize(1);
        // Course sans véhicule : aucune vue du chauffeur (voir RideDriverRealtimeMessagesTests).
        for (RealtimeAudience audience : List.of(RealtimeAudience.BACK_OFFICE, RealtimeAudience.PASSENGER)) {
            RealtimeMessage awaited = onStatus(statusDestination, audience, "PAYMENT_AWAITED");
            RealtimeMessage timeout = onStatus(statusDestination, audience, "PAYMENT_TIMEOUT");
            assertThat(((RideRealtimeMessages.PaymentAwaitedData) awaited.data()).revision())
                    .isEqualTo(ride.revision());
            assertThat(((RideRealtimeMessages.PaymentTimeoutData) timeout.data()).lastPaymentStatus())
                    .isEqualTo("FAILED");
        }
        RealtimeMessage backOfficeAwaited = onStatus(statusDestination, RealtimeAudience.BACK_OFFICE, "PAYMENT_AWAITED");
        RealtimeMessage passengerAwaited = onStatus(statusDestination, RealtimeAudience.PASSENGER, "PAYMENT_AWAITED");
        assertThat(passengerAwaited.messageId()).isEqualTo(backOfficeAwaited.messageId());
        RideRealtimeMessages.PaymentAwaitedData passengerData =
                (RideRealtimeMessages.PaymentAwaitedData) passengerAwaited.data();
        assertThat(passengerData.ride().shiftId()).isNull();
        assertThat(((RideRealtimeMessages.PaymentAwaitedData) backOfficeAwaited.data()).ride().shiftId())
                .isEqualTo(SHIFT);
    }

    @Test
    void aPaymentReceivedHidesTheCashierAccountFromThePassengerOnly() {
        StoredRide ride = paid(PaymentMethod.CASH);
        TransactionSynchronizationManager.initSynchronization();

        messages.paymentReceived(ride, cashPayment(ride));
        complete(true);

        String statusDestination = "/topic/rides/" + ride.id() + "/status";
        RealtimeMessage backOffice = (RealtimeMessage) sent(statusDestination, RealtimeAudience.BACK_OFFICE);
        RealtimeMessage passenger = (RealtimeMessage) sent(statusDestination, RealtimeAudience.PASSENGER);
        assertThat(passenger.messageId()).isEqualTo(backOffice.messageId());
        RideRealtimeMessages.PaymentReceivedData boData = (RideRealtimeMessages.PaymentReceivedData) backOffice.data();
        RideRealtimeMessages.PaymentReceivedData paData = (RideRealtimeMessages.PaymentReceivedData) passenger.data();
        assertThat(boData.payment().recordedBy().userId()).isEqualTo(ACTOR);
        assertThat(paData.payment().recordedBy().userId()).isNull();
        assertThat(paData.payment().recordedBy().role()).isEqualTo("DRIVER");
        assertThat(paData.payment().id()).isEqualTo(boData.payment().id());
        assertThat(paData.payment().revision()).isEqualTo(boData.payment().revision());
        assertThat(paData.revision()).isEqualTo(boData.revision());
        assertThat(paData.receiptAvailable()).isTrue();
        assertThat(paData.ride().status()).isEqualTo(RideStatus.PAYEE);
        assertThat(paData.ride().finalPriceXof()).isEqualTo(500L);
    }

    /** Messages envoyés au courtier à {@code destination}, toutes vues confondues. */
    private List<Object> sentOn(String destination) {
        List<Object> found = new ArrayList<>();
        for (Invocation invocation : Mockito.mockingDetails(messaging).getInvocations()) {
            Object[] args = invocation.getArguments();
            if (invocation.getMethod().getName().equals("convertAndSend") && destination.equals(args[0])) {
                found.add(args[1]);
            }
        }
        return found;
    }

    /** Le seul message envoyé à {@code destination} avec l'en-tête interne de la catégorie {@code audience}. */
    private Object sent(String destination, RealtimeAudience audience) {
        List<Object> found = new ArrayList<>();
        for (Invocation invocation : Mockito.mockingDetails(messaging).getInvocations()) {
            Object[] args = invocation.getArguments();
            if (invocation.getMethod().getName().equals("convertAndSend")
                    && args.length == 3
                    && destination.equals(args[0])
                    && args[2] instanceof Map<?, ?> headers
                    && audience.name().equals(headers.get(RealtimeAudience.HEADER))) {
                found.add(args[1]);
            }
        }
        assertThat(found).as(destination + " " + audience).hasSize(1);
        return found.get(0);
    }

    /** Le message de type {@code type} envoyé à {@code destination} pour la catégorie {@code audience}. */
    private RealtimeMessage onStatus(String destination, RealtimeAudience audience, String type) {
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

    /** Course {@code TERMINEE} à l'état où la fin de course l'écrit ({@code RideService#complete}). */
    private static StoredRide terminated(
            PaymentMethod method, long announced, long discount, long due, Instant deadline) {
        StoredRide base = ride(RideStatus.TERMINEE, null, SHIFT, NOW);
        return new StoredRide(
                base.id(), base.origin(), RideStatus.TERMINEE, 5L, 6L, base.driverId(), base.vehicleId(),
                base.shiftId(), base.pickup(), base.dropoff(), base.fareId(), announced, discount, due, method,
                base.customer(), base.priceEstimateId(), base.driverNote(), base.createdAt(), base.acceptedAt(),
                base.arrivedAt(), base.startedAt(), NOW, null, null, base.passengerId(), deadline, null);
    }

    /** Course {@code PAYEE} à l'état où {@code RideService#applySucceededPayment} l'écrit. */
    private static StoredRide paid(PaymentMethod method) {
        StoredRide finished = terminated(method, 500L, 0L, 500L, null);
        return finished.paid(UUID.fromString("0190d0a0-0000-7000-8000-0000000007d3"), 500L, NOW);
    }

    private static RidePaymentUpdates.PaymentMessage cashPayment(StoredRide ride) {
        return new RidePaymentUpdates.PaymentMessage(
                UUID.fromString("0190d0a0-0000-7000-8000-0000000007d3"),
                ride.id(),
                "CASH",
                "CASH_COLLECTION",
                "SUCCEEDED",
                1L,
                500L,
                500L,
                500L,
                0L,
                0L,
                null,
                null,
                null,
                new RidePaymentUpdates.PaymentMessage.Author(ACTOR, "DRIVER", null),
                null,
                null,
                NOW,
                NOW);
    }

    private static RideStatusChanged transition(StoredRide ride) {
        return new RideStatusChanged(
                ride.id(),
                ride.version(),
                ride.revision(),
                ride.origin(),
                RideStatus.SUR_PLACE,
                RideStatus.EN_COURSE,
                new RideStatusChanged.Actor(ACTOR, Role.DRIVER),
                ride.passengerId(),
                ride.driverId(),
                ride.vehicleId(),
                ride.shiftId(),
                NOW);
    }

    /** Fin de transaction telle que la joue le gestionnaire : {@code afterCommit} seulement si elle est validée. */
    private static void complete(boolean committed) {
        var synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        for (TransactionSynchronization synchronization : synchronizations) {
            if (committed) {
                synchronization.afterCommit();
            }
            synchronization.afterCompletion(committed
                    ? TransactionSynchronization.STATUS_COMMITTED
                    : TransactionSynchronization.STATUS_ROLLED_BACK);
        }
    }
}
