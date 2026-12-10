package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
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
import sn.fidju.ride.RideViews.DriverSummary;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;
import sn.fidju.shared.RealtimeAudience;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.shared.TestRealtimePublishers;

/**
 * Chauffeur de la course ({@code Ride.driver}, {@code DriverSummary}) : servi au back-office seulement (identifiant,
 * prénom, nom), sans numéro ni note ; {@code null} pour le passager et le chauffeur, pour une course sans chauffeur et
 * pour un chauffeur inconnu de l'annuaire. Sans base. Données fictives.
 */
class RideDriverViewTests {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-0000000007c1");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-0000000007b1");

    private final UserDirectory users = mock(UserDirectory.class);
    private final RideDrivers drivers = new RideDrivers(users);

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
            DriverSummary driver = drivers.of(ride, reader, new HashMap<>());
            assertThat(driver).isEqualTo(new DriverSummary(DRIVER, "Awa", "Fictive"));
            JsonNode json = JSON.valueToTree(RideView.of(ride, null, driver, reader)).path("driver");
            assertThat(json.path("id").asText()).isEqualTo(DRIVER.toString());
            assertThat(json.path("firstName").asText()).isEqualTo("Awa");
            assertThat(json.path("lastName").asText()).isEqualTo("Fictive");
            assertThat(json.path("contactPhoneNumber").isMissingNode() || json.path("contactPhoneNumber").isNull())
                    .isTrue();
            assertThat(json.path("averageRating").isMissingNode() || json.path("averageRating").isNull())
                    .isTrue();
        }
    }

    @Test
    void thePassengerAndTheDriverKeepANullDriver() {
        knownDriver();
        StoredRide ride = DriverPositionRulesTests.ride(RideStatus.ACCEPTEE, null, SHIFT, NOW);

        RideReader passenger = new RideReader(UUID.randomUUID(), Set.of(Role.PASSENGER));
        RideReader driver = new RideReader(DRIVER, Set.of(Role.DRIVER), UUID.randomUUID());
        assertThat(drivers.of(ride, passenger, new HashMap<>())).isNull();
        assertThat(drivers.of(ride, driver, new HashMap<>())).isNull();
        assertThat(RideView.of(ride, null, passenger).driver()).isNull();
        assertThat(RideView.of(ride, null, driver).driver()).isNull();
    }

    @Test
    void aRideWithoutADriverHasANullDriverAndTheDirectoryIsNotRead() {
        StoredRide searching = unassigned(RideStatus.RECHERCHE);
        RideReader operator = new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR));

        assertThat(drivers.of(searching, operator, new HashMap<>())).isNull();
        verify(users, times(0)).findById(any());
    }

    @Test
    void aDriverUnknownToTheDirectoryGivesANullDriverWithoutError() {
        when(users.findById(DRIVER)).thenReturn(Optional.empty());
        StoredRide ride = DriverPositionRulesTests.ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        RideReader operator = new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR));

        assertThat(drivers.of(ride, operator, new HashMap<>())).isNull();
    }

    @Test
    void aPageReadsEachDriverOnce() {
        knownDriver();
        StoredRide first = DriverPositionRulesTests.ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        StoredRide second = DriverPositionRulesTests.ride(RideStatus.TERMINEE, null, SHIFT, NOW);
        RideReader operator = new RideReader(UUID.randomUUID(), Set.of(Role.OPERATOR));
        var cache = new HashMap<UUID, Optional<DriverSummary>>();

        drivers.of(first, operator, cache);
        drivers.of(second, operator, cache);

        verify(users, times(1)).findById(DRIVER);
    }

    @Test
    void theBackOfficeMessageCarriesTheDriverOnBothDestinationsAndNeverTheRideSeenByAPassenger() {
        knownDriver();
        SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
        RideRealtimeMessages messages = new RideRealtimeMessages(
                TestRealtimePublishers.of(messaging, Clock.fixed(NOW, ZoneOffset.UTC)),
                mock(FleetService.class),
                drivers,
                RideRealtimeMessagesTests.mapper());
        StoredRide ride = DriverPositionRulesTests.ride(RideStatus.EN_COURSE, null, SHIFT, NOW);
        TransactionSynchronizationManager.initSynchronization();

        messages.updated(ride, List.of("dropoff"));
        var synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        synchronizations.forEach(TransactionSynchronization::afterCommit);

        String status = "/topic/rides/" + ride.id() + "/status";
        for (Object sent : List.of(
                sent(messaging, "/topic/fleet/rides", RealtimeAudience.BACK_OFFICE),
                sent(messaging, status, RealtimeAudience.BACK_OFFICE))) {
            RideRealtimeMessages.RideUpdatedData data =
                    (RideRealtimeMessages.RideUpdatedData) ((RealtimeMessage) sent).data();
            assertThat(data.ride().driver()).isEqualTo(new DriverSummary(DRIVER, "Awa", "Fictive"));
        }
        // La vue du passager du même message, sur le statut de la course, n'a pas de chauffeur.
        RideRealtimeMessages.RideUpdatedData passengerData = (RideRealtimeMessages.RideUpdatedData)
                ((RealtimeMessage) sent(messaging, status, RealtimeAudience.PASSENGER)).data();
        assertThat(passengerData.ride().driver()).isNull();
        assertThat(RideView.of(ride, null, new RideReader(UUID.randomUUID(), Set.of(Role.PASSENGER)))
                        .driver())
                .isNull();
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

        RideView view = RideView.of(anonymized, null, drivers.of(anonymized, operator, new HashMap<>()), operator);

        assertThat(view.anonymizedAt()).isEqualTo(NOW);
        assertThat(view.driver()).isEqualTo(new DriverSummary(DRIVER, "Awa", "Fictive"));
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
