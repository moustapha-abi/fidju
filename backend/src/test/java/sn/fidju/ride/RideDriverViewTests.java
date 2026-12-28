package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.fleet.FleetService;
import sn.fidju.driver.DriverRatings;
import sn.fidju.ride.RideViews.DriverSummary;
import sn.fidju.ride.RideViews.PassengerDriver;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.ride.RideViews.StaffDriver;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;
import sn.fidju.shared.RealtimeAudience;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.shared.TestRealtimePublishers;

/**
 * Chauffeur de la course ({@code Ride.driver}, {@code DriverSummary}) : au back-office, identifiant, prénom et nom, sans
 * numéro ni note ; au passager, pendant {@code ACCEPTEE}, {@code SUR_PLACE} et {@code EN_COURSE} seulement,
 * identifiant, prénom et note moyenne (ADR 0033), sans nom de famille ni numéro ; {@code null} pour le chauffeur, pour
 * une course sans chauffeur, pour un chauffeur inconnu de l'annuaire et pour le passager dans tout autre statut. Sans
 * base. Données fictives.
 */
class RideDriverViewTests {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-0000000007c1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000007b1");

    private final UserDirectory users = mock(UserDirectory.class);
    private final DriverRatings ratings = mock(DriverRatings.class);
    private final RideDrivers drivers = new RideDrivers(users, ratings, Clock.fixed(NOW, ZoneOffset.UTC));

    @AfterEach
    void closeSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE", "TERMINEE", "PAYEE"})
    void theBackOfficeSeesTheDriverOfTheRideWithoutPhoneNorRating(RideStatus status) {
        knownDriver();
        StoredRide ride = DriverPositionRulesTests.ride(status, null, SHIFT, NOW);

        for (Role role : List.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT)) {
            RideReader reader = new RideReader(UUID.randomUUID(), Set.of(role));
            DriverSummary driver = drivers.of(ride, reader, drivers.lookups());
            assertThat(driver).isEqualTo(new StaffDriver(DRIVER, "Awa", "Fictive"));
            JsonNode json = JSON.valueToTree(RideView.of(ride, null, driver, reader)).path("driver");
            assertThat(json.path("id").asText()).isEqualTo(DRIVER.toString());
            assertThat(json.path("firstName").asText()).isEqualTo("Awa");
            assertThat(json.path("lastName").asText()).isEqualTo("Fictive");
            assertThat(json.path("contactPhoneNumber").isMissingNode() || json.path("contactPhoneNumber").isNull())
                    .isTrue();
            // Jamais la note au back-office : clé absente, et aucune lecture de note.
            assertThat(json.has("averageRating")).isFalse();
        }
        verify(ratings, never()).averageAt(any(), any());
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void thePassengerSeesIdFirstNameAndRatingNeverTheFamilyNameNorThePhone(RideStatus status) {
        knownDriver();
        when(ratings.averageAt(DRIVER, NOW)).thenReturn(Optional.of(new BigDecimal("4.4")));
        StoredRide ride = DriverPositionRulesTests.ride(status, null, SHIFT, NOW);
        RideReader passenger = RideReader.passengerOf(UUID.randomUUID());

        DriverSummary driver = drivers.of(ride, passenger, drivers.lookups());

        assertThat(driver).isEqualTo(new PassengerDriver(DRIVER, "Awa", new BigDecimal("4.4")));
        JsonNode json = JSON.valueToTree(RideView.of(ride, null, driver, passenger)).path("driver");
        assertThat(json.path("id").asText()).isEqualTo(DRIVER.toString());
        assertThat(json.path("firstName").asText()).isEqualTo("Awa");
        assertThat(json.path("averageRating").decimalValue()).isEqualByComparingTo("4.4");
        assertThat(json.has("lastName")).isFalse();
        assertThat(json.has("contactPhoneNumber")).isFalse();
        assertThat(json.size()).isEqualTo(3);
        assertThat(JSON.valueToTree(RideView.of(ride, null, driver, passenger)).toString())
                .doesNotContain("Fictive")
                .doesNotContain("700000051");
    }

    @Test
    void belowTheThresholdTheRatingIsAnExplicitNullAndTheDriverIsStillServed() {
        knownDriver();
        when(ratings.averageAt(DRIVER, NOW)).thenReturn(Optional.empty());
        StoredRide ride = DriverPositionRulesTests.ride(RideStatus.ACCEPTEE, null, SHIFT, NOW);
        RideReader passenger = RideReader.passengerOf(UUID.randomUUID());

        JsonNode json = JSON.valueToTree(RideView.of(ride, null, drivers.of(ride, passenger, drivers.lookups()), passenger))
                .path("driver");

        assertThat(json.path("firstName").asText()).isEqualTo("Awa");
        assertThat(json.has("averageRating")).isTrue();
        assertThat(json.path("averageRating").isNull()).isTrue();
    }

    @Test
    void theRatingIsReadAtTheInstantOfTheReading() {
        knownDriver();
        when(ratings.averageAt(any(), any())).thenReturn(Optional.empty());

        drivers.of(
                DriverPositionRulesTests.ride(RideStatus.EN_COURSE, null, SHIFT, NOW),
                RideReader.passengerOf(UUID.randomUUID()),
                drivers.lookups());

        verify(ratings).averageAt(DRIVER, NOW);
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "TERMINEE", "PAYEE"})
    void inEveryOtherStatusThePassengerKeepsANullDriverAndNothingIsRead(RideStatus status) {
        knownDriver();
        StoredRide ride = DriverPositionRulesTests.ride(status, null, SHIFT, NOW);

        assertThat(drivers.of(ride, RideReader.passengerOf(UUID.randomUUID()), drivers.lookups()))
                .isNull();
        verify(users, never()).findById(any());
        verify(ratings, never()).averageAt(any(), any());
    }

    @Test
    void aCancelledRideKeepsANullDriverForThePassenger() {
        knownDriver();
        StoredRide cancelled = DriverPositionRulesTests.ride(RideStatus.ACCEPTEE, null, SHIFT, NOW)
                .cancelled(UUID.randomUUID(), Role.PASSENGER, "Motif fictif", NOW);

        assertThat(drivers.of(cancelled, RideReader.passengerOf(UUID.randomUUID()), drivers.lookups()))
                .isNull();
        verify(ratings, never()).averageAt(any(), any());
    }

    @Test
    void aDriverUnknownToTheDirectoryGivesANullDriverToThePassengerWithoutErrorNorRatingRead() {
        when(users.findById(DRIVER)).thenReturn(Optional.empty());
        StoredRide ride = DriverPositionRulesTests.ride(RideStatus.EN_COURSE, null, SHIFT, NOW);

        assertThat(drivers.of(ride, RideReader.passengerOf(UUID.randomUUID()), drivers.lookups()))
                .isNull();
        verify(ratings, never()).averageAt(any(), any());
    }

    @Test
    void aPassengerPageReadsEachDriverAndEachRatingOnce() {
        knownDriver();
        when(ratings.averageAt(DRIVER, NOW)).thenReturn(Optional.of(new BigDecimal("5.0")));
        RideReader passenger = RideReader.passengerOf(UUID.randomUUID());
        RideDrivers.Lookups lookups = drivers.lookups();

        for (RideStatus status : List.of(RideStatus.ACCEPTEE, RideStatus.EN_COURSE, RideStatus.TERMINEE)) {
            drivers.of(DriverPositionRulesTests.ride(status, null, SHIFT, NOW), passenger, lookups);
        }

        verify(users, times(1)).findById(DRIVER);
        verify(ratings, times(1)).averageAt(DRIVER, NOW);
    }

    @Test
    void noToStringShowsTheNamesNorTheRating() {
        assertThat(new StaffDriver(DRIVER, "Awa", "Fictive").toString())
                .doesNotContain("Awa")
                .doesNotContain("Fictive");
        assertThat(new PassengerDriver(DRIVER, "Awa", new BigDecimal("4.4")).toString())
                .doesNotContain("Awa")
                .doesNotContain("4.4");
    }

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE", "TERMINEE"})
    void theDriverKeepsANullDriverInEveryStatus(RideStatus status) {
        knownDriver();
        StoredRide ride = DriverPositionRulesTests.ride(status, null, SHIFT, NOW);

        RideReader driver = new RideReader(DRIVER, Set.of(Role.DRIVER), UUID.randomUUID());
        assertThat(drivers.of(ride, driver, drivers.lookups())).isNull();
        assertThat(RideView.of(ride, null, driver).driver()).isNull();
        verify(ratings, never()).averageAt(any(), any());
    }

    @Test
    void aRideWithoutADriverHasANullDriverAndTheDirectoryIsNotRead() {
        StoredRide searching = unassigned(RideStatus.RECHERCHE);
        RideReader operator = new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR));

        assertThat(drivers.of(searching, operator, drivers.lookups())).isNull();
        verify(users, times(0)).findById(any());
    }

    @Test
    void aDriverUnknownToTheDirectoryGivesANullDriverWithoutError() {
        when(users.findById(DRIVER)).thenReturn(Optional.empty());
        StoredRide ride = DriverPositionRulesTests.ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        RideReader operator = new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR));

        assertThat(drivers.of(ride, operator, drivers.lookups())).isNull();
    }

    @Test
    void aPageReadsEachDriverOnce() {
        knownDriver();
        StoredRide first = DriverPositionRulesTests.ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        StoredRide second = DriverPositionRulesTests.ride(RideStatus.TERMINEE, null, SHIFT, NOW);
        RideReader operator = new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR));
        RideDrivers.Lookups cache = drivers.lookups();

        drivers.of(first, operator, cache);
        drivers.of(second, operator, cache);

        verify(users, times(1)).findById(DRIVER);
    }

    @Test
    void theBackOfficeMessageCarriesTheStaffDriverAndThePassengerMessageTheRatedOneNeverTheOtherCategory() {
        knownDriver();
        when(ratings.averageAt(DRIVER, NOW)).thenReturn(Optional.of(new BigDecimal("4.8")));
        SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
        StoredRide ride = DriverPositionRulesTests.ride(RideStatus.EN_COURSE, null, SHIFT, NOW);

        publishUpdated(messaging, ride);

        String status = "/topic/rides/" + ride.id() + "/status";
        for (Object sent : List.of(
                sent(messaging, "/topic/fleet/rides", RealtimeAudience.BACK_OFFICE),
                sent(messaging, status, RealtimeAudience.BACK_OFFICE))) {
            RideRealtimeMessages.RideUpdatedData data =
                    (RideRealtimeMessages.RideUpdatedData) ((RealtimeMessage) sent).data();
            // Le back-office reçoit le nom de famille et jamais la note.
            assertThat(data.ride().driver()).isEqualTo(new StaffDriver(DRIVER, "Awa", "Fictive"));
            assertThat(JSON.valueToTree(data.ride()).path("driver").has("averageRating"))
                    .isFalse();
        }
        // Le passager reçoit prénom et note, jamais le nom de famille.
        RideRealtimeMessages.RideUpdatedData passengerData = (RideRealtimeMessages.RideUpdatedData)
                ((RealtimeMessage) sent(messaging, status, RealtimeAudience.PASSENGER)).data();
        assertThat(passengerData.ride().driver()).isEqualTo(new PassengerDriver(DRIVER, "Awa", new BigDecimal("4.8")));
        assertThat(JSON.valueToTree(passengerData).toString()).doesNotContain("Fictive");
        // Un seul jeu de lectures pour les vues du message.
        verify(users, times(1)).findById(DRIVER);
        verify(ratings, times(1)).averageAt(DRIVER, NOW);
    }

    @Test
    void thePassengerMessageOfAFinishedRideHasNoDriverAndReadsNoRating() {
        knownDriver();
        SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
        StoredRide ride = DriverPositionRulesTests.ride(RideStatus.TERMINEE, null, SHIFT, NOW);

        publishUpdated(messaging, ride);

        RideRealtimeMessages.RideUpdatedData passengerData = (RideRealtimeMessages.RideUpdatedData)
                ((RealtimeMessage) sent(messaging, "/topic/rides/" + ride.id() + "/status", RealtimeAudience.PASSENGER))
                        .data();
        assertThat(passengerData.ride().driver()).isNull();
        verify(ratings, never()).averageAt(any(), any());
    }

    private void publishUpdated(SimpMessagingTemplate messaging, StoredRide ride) {
        RideRealtimeMessages messages = new RideRealtimeMessages(
                TestRealtimePublishers.of(messaging, Clock.fixed(NOW, ZoneOffset.UTC)),
                mock(FleetService.class),
                drivers,
                RideRealtimeMessagesTests.mapper());
        TransactionSynchronizationManager.initSynchronization();
        messages.updated(ride, List.of("dropoff"));
        var synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        synchronizations.forEach(TransactionSynchronization::afterCommit);
    }

    @Test
    void anAnonymizedRideKeepsItsDriverInTheBackOfficeView() {
        knownDriver();
        StoredRide base = DriverPositionRulesTests.ride(RideStatus.TERMINEE, null, SHIFT, NOW);
        StoredRide anonymized = new StoredRide(
                base.id(), base.origin(), base.status(), base.version(), base.revision(), base.driverId(),
                base.vehicleId(), base.shiftId(), null, null, base.fareId(), base.announcedPriceXof(),
                base.discountXof(), base.amountDueXof(), base.paymentMethod(), null, base.priceEstimateId(), null,
                base.createdAt(), base.acceptedAt(), base.arrivedAt(), base.startedAt(), base.completedAt(), null,
                null, base.passengerId(), null, NOW);
        RideReader operator = new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR));

        RideView view = RideView.of(anonymized, null, drivers.of(anonymized, operator, drivers.lookups()), operator);

        assertThat(view.anonymizedAt()).isEqualTo(NOW);
        assertThat(view.driver()).isEqualTo(new StaffDriver(DRIVER, "Awa", "Fictive"));
    }

    private void knownDriver() {
        when(users.findById(DRIVER))
                .thenReturn(Optional.of(new DirectoryUser(
                        DRIVER,
                        PhoneNumber.of("+221700000051"),
                        "Awa",
                        "Fictive",
                        Language.FR,
                        Set.of(Role.DRIVER),
                        true,
                        "MAT-051")));
    }

    private static StoredRide unassigned(RideStatus status) {
        StoredRide base = DriverPositionRulesTests.ride(RideStatus.ACCEPTEE, null, SHIFT, NOW);
        return new StoredRide(
                base.id(), base.origin(), status, base.version(), base.revision(), null, null, null, base.pickup(),
                base.dropoff(), base.fareId(), base.announcedPriceXof(), base.discountXof(), base.amountDueXof(),
                base.paymentMethod(), base.customer(), base.priceEstimateId(), base.driverNote(), base.createdAt(),
                null, null, null, null, null, null, base.passengerId(), null, null);
    }

    /** Le seul message envoyé à {@code destination} avec l'en-tête interne de la catégorie {@code audience}. */
    private static Object sent(SimpMessagingTemplate messaging, String destination, RealtimeAudience audience) {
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
}
