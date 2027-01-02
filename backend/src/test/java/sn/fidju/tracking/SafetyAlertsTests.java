package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.MaintenancePlanService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.IdGenerator;
import sn.fidju.shared.PhoneNumber;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.shared.TestRealtimePublishers;
import sn.fidju.tracking.AlertMessages.AlertData;
import sn.fidju.tracking.AlertRegistry.OpenedSafetyAlert;
import sn.fidju.tracking.AlertRegistry.SafetyAlertOpening;
import sn.fidju.tracking.AlertRepository.NewSafetyAlert;
import sn.fidju.tracking.AlertRepository.StoredAlert;

/**
 * Création de l'alerte {@code SAFETY} par {@link AlertRegistry} (L1-SAF-01, partie 1), sans base : écriture au registre
 * avec l'heure du serveur, vue du back-office (même projection que {@code getAlert}) publiée sur {@code /topic/alerts}
 * après la validation seulement, vue rendue à la personne qui déclenche, visibilité et accusé de réception par rôle,
 * minimisation (#59, constat C25).
 *
 * <p>Vrai {@link sn.fidju.shared.RealtimePublisher} sur un courtier simulé ; la synchronisation des transactions est
 * ouverte et close à la main. Noms, numéros et coordonnées fictifs et reconnaissables.
 */
class SafetyAlertsTests {

    private static final Instant NOW = Instant.parse("2026-11-12T09:30:00.123456Z");
    private static final Instant SERVER_TIME = Instant.parse("2026-11-12T09:30:00.123Z");
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-00000000c101");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000c102");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000c103");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-00000000c104");
    private static final UUID PASSENGER = UUID.fromString("0190d0a0-0000-7000-8000-00000000c105");
    private static final GeoPoint POINT = new GeoPoint(12.5671234, -16.2781234);

    private static final String DRIVER_FIRST = "Prénomchauffeur";
    private static final String DRIVER_LAST = "Nomchauffeur";
    private static final String PASSENGER_FIRST = "Prénompassager";
    private static final String PASSENGER_LAST = "Nompassager";
    private static final String PASSENGER_PHONE = "+221770001234";

    private final SimpMessagingTemplate broker = mock(SimpMessagingTemplate.class);
    private final AlertRepository alerts = mock(AlertRepository.class);
    private final FleetService fleet = mock(FleetService.class);
    private final MaintenancePlanService plans = mock(MaintenancePlanService.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final AlertViews views = new AlertViews(fleet, plans, users);
    private final AlertMessages messages =
            new AlertMessages(TestRealtimePublishers.of(broker, clock), alerts, views);
    private final ObjectMapper mapper = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();
    private final TrackingIdempotentRequestRepository requests = mock(TrackingIdempotentRequestRepository.class);
    private final SafetyAlerts registry = new SafetyAlerts(alerts, messages, views, mock(HeldSafetyAlerts.class),
            requests, mapper, new IdGenerator(), clock, mock(PlatformTransactionManager.class));

    private NewSafetyAlert written;

    @AfterEach
    void closeSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ---------------------------------------------------------------- détachement d'un compte (L1-ACC-03)

    @Test
    void detachingAPassengerRedactsTheMemorisedAnswersOfTheDetachedAlertsOnly() {
        UUID passenger = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        org.mockito.Mockito.when(alerts.detachPassenger(passenger))
                .thenReturn(java.util.List.of(first, second), java.util.List.of());

        assertThat(registry.detachPassenger(passenger)).containsExactly(first, second);
        assertThat(registry.detachPassenger(passenger)).isEmpty();

        org.mockito.Mockito.verify(requests).redactPassenger(first);
        org.mockito.Mockito.verify(requests).redactPassenger(second);
        org.mockito.Mockito.verifyNoMoreInteractions(requests);
    }

    // ---------------------------------------------------------------- écriture au registre

    @Test
    void theAlertIsWrittenOpenWithTheServerTimeTheAuthorAndThePassenger() {
        registryKnowsPeople();

        OpenedSafetyAlert opened = registry.openSafetyAlert(opening(Role.PASSENGER, POINT));

        assertThat(written.id()).isEqualTo(opened.id());
        assertThat(written.id().version()).isEqualTo(7);
        assertThat(written.rideId()).isEqualTo(RIDE);
        assertThat(written.vehicleId()).isEqualTo(VEHICLE);
        assertThat(written.driverId()).isEqualTo(DRIVER);
        assertThat(written.shiftId()).isEqualTo(SHIFT);
        assertThat(written.safety().raisedById()).isEqualTo(PASSENGER);
        assertThat(written.safety().raisedByRole()).isEqualTo("PASSENGER");
        assertThat(written.safety().passengerId()).isEqualTo(PASSENGER);
        assertThat(written.position()).isEqualTo(POINT);
        // Heure du serveur, tronquée à la milliseconde, pour la création comme pour la réception de la position.
        assertThat(written.createdAt()).isEqualTo(SERVER_TIME);
        assertThat(written.positionRecordedAt()).isEqualTo(SERVER_TIME);
    }

    @Test
    void withoutPositionNeitherPositionNorItsTimeIsWritten() {
        registryKnowsPeople();

        registry.openSafetyAlert(opening(Role.DRIVER, null));

        assertThat(written.position()).isNull();
        assertThat(written.positionRecordedAt()).isNull();
        assertThat(written.createdAt()).isEqualTo(SERVER_TIME);
    }

    @Test
    void onlyAPassengerOrADriverCanRaiseAnAlert() {
        for (Role role : EnumSet.complementOf(EnumSet.of(Role.PASSENGER, Role.DRIVER))) {
            assertThatThrownBy(() -> opening(role, POINT)).as(role.name()).isInstanceOf(IllegalArgumentException.class);
        }
    }

    // ---------------------------------------------------------------- vue rendue à l'auteur

    @Test
    void theRaiserReceivesTheAlertWithoutTheLastNameOfTheDriverNorAnyPhoneNumber() {
        registryKnowsPeople();

        JsonNode alert = registry.openSafetyAlert(opening(Role.PASSENGER, POINT)).alert();

        assertThat(alert.get("type").asText()).isEqualTo("SAFETY");
        assertThat(alert.get("status").asText()).isEqualTo("OPEN");
        assertThat(alert.get("rideId").asText()).isEqualTo(RIDE.toString());
        assertThat(alert.get("createdAt").asText()).isEqualTo(SERVER_TIME.toString());
        assertThat(alert.get("position").get("lat").asDouble()).isEqualTo(POINT.lat());
        assertThat(alert.get("position").get("lng").asDouble()).isEqualTo(POINT.lng());
        assertThat(alert.get("positionRecordedAt").asText()).isEqualTo(SERVER_TIME.toString());
        assertThat(alert.get("raisedBy").get("userId").asText()).isEqualTo(PASSENGER.toString());
        assertThat(alert.get("raisedBy").get("role").asText()).isEqualTo("PASSENGER");
        assertThat(alert.get("raisedBy").get("displayName").isNull()).isTrue();
        assertThat(alert.get("vehicle").get("plateNumber").asText()).isEqualTo("ZG-SAF-01");
        assertThat(alert.get("driver").get("firstName").asText()).isEqualTo(DRIVER_FIRST);
        assertThat(alert.get("driver").get("lastName").isNull()).isTrue();
        assertThat(alert.get("passenger").get("id").asText()).isEqualTo(PASSENGER.toString());
        // Profil passager limité au nom d'affichage : le prénom, sans nom de famille ni numéro.
        assertThat(alert.get("passenger").get("displayName").asText()).isEqualTo(PASSENGER_FIRST);
        assertThat(alert.get("passenger").has("phoneNumber")).isFalse();
        assertThat(alert.toString()).doesNotContain(DRIVER_LAST, PASSENGER_LAST, PASSENGER_PHONE, "770001234");
    }

    // ---------------------------------------------------------------- vue du back-office, temps réel

    @Test
    void alertRaisedIsPublishedOnTopicAlertsWithTheViewOfGetAlertAfterTheCommit() {
        registryKnowsPeople();
        TransactionSynchronizationManager.initSynchronization();

        OpenedSafetyAlert opened = registry.openSafetyAlert(opening(Role.DRIVER, POINT));
        verify(broker, never()).convertAndSend(anyString(), any(Object.class));
        complete(true);

        RealtimeMessage message = sent();
        assertThat(message.type()).isEqualTo("ALERT_RAISED");
        assertThat(message.messageId().version()).isEqualTo(7);
        assertThat(message.sentAt()).isEqualTo(NOW.truncatedTo(java.time.temporal.ChronoUnit.MILLIS));
        Alert alert = ((AlertData) message.data()).alert();
        assertThat(alert.id()).isEqualTo(opened.id());
        assertThat(alert.type()).isEqualTo(AlertType.SAFETY);
        assertThat(alert.status()).isEqualTo(AlertStatus.OPEN);
        assertThat(alert.rideId()).isEqualTo(RIDE);
        assertThat(alert.position()).isEqualTo(POINT);
        assertThat(alert.raisedBy()).isEqualTo(new Alert.ActorView(DRIVER, "DRIVER", null));
        assertThat(alert.passenger()).isEqualTo(new Alert.PassengerView(PASSENGER, PASSENGER_FIRST));
        // Vue du back-office : le nom de famille du chauffeur y est, comme pour les autres alertes.
        assertThat(alert.driver().lastName()).isEqualTo(DRIVER_LAST);
        // Exactement la vue de getAlert.
        AlertService service = new AlertService(alerts, views, messages, clock);
        assertThat(alert).isEqualTo(service.get(reader(Role.SUPPORT), opened.id()));
    }

    @Test
    void nothingIsPublishedWhenTheTransactionIsRolledBack() {
        registryKnowsPeople();
        TransactionSynchronizationManager.initSynchronization();

        registry.openSafetyAlert(opening(Role.DRIVER, POINT));
        complete(false);

        verify(broker, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void aRideWithoutPassengerAccountGivesAnAlertWithAPassengerWithoutIdentity() {
        registryKnowsPeople();

        JsonNode alert = registry.openSafetyAlert(new SafetyAlertOpening(
                        RIDE, VEHICLE, DRIVER, SHIFT, null, DRIVER, Role.DRIVER, null))
                .alert();

        // Contrat : « passenger » est un PassengerSummary ou null, jamais un objet vide.
        assertThat(alert.get("passenger").isNull()).isTrue();
        assertThat(alert.get("position").isNull()).isTrue();
        assertThat(alert.get("positionRecordedAt").isNull()).isTrue();
    }

    @Test
    void aPassengerUnknownToTheDirectoryHasNoDisplayName() {
        registryKnowsPeople();
        when(users.findById(PASSENGER)).thenReturn(Optional.empty());

        JsonNode alert = registry.openSafetyAlert(opening(Role.DRIVER, POINT)).alert();

        assertThat(alert.get("passenger").get("id").asText()).isEqualTo(PASSENGER.toString());
        assertThat(alert.get("passenger").get("displayName").isNull()).isTrue();
    }

    // ---------------------------------------------------------------- rôles du back-office

    @Test
    void theFourRolesOfTheBackOfficeSeeASafetyAlertAndTheThreeAcknowledgersCanAcknowledgeIt() {
        for (Role role : Set.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN)) {
            assertThat(AlertVisibility.isVisible(AlertType.SAFETY, Set.of(role))).as(role.name()).isTrue();
        }
        for (Role role : Set.of(Role.PASSENGER, Role.DRIVER)) {
            assertThat(AlertVisibility.isVisible(AlertType.SAFETY, Set.of(role))).as(role.name()).isFalse();
        }
        for (Role role : Set.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.ADMIN)) {
            assertThat(AlertVisibility.acknowledgerRole(AlertType.SAFETY, Set.of(role))).contains(role);
        }
        assertThat(AlertVisibility.acknowledgerRole(AlertType.SAFETY, Set.of(Role.SUPPORT))).isEmpty();
    }

    @Test
    void aSafetyAlertCanBeAcknowledgedAndTheUpdateIsPublished() {
        registryKnowsPeople();
        OpenedSafetyAlert opened = registry.openSafetyAlert(opening(Role.PASSENGER, POINT));
        StoredAlert open = stored(written);
        StoredAlert acknowledged = new StoredAlert(open.id(), open.type(), AlertStatus.ACKNOWLEDGED, open.vehicleId(),
                open.driverId(), open.shiftId(), open.rideId(), open.position(), open.positionRecordedAt(),
                open.createdAt(), SERVER_TIME.plusSeconds(5), UUID.randomUUID(), "OPERATOR", null, null, null,
                open.safety());
        when(alerts.find(opened.id())).thenReturn(Optional.of(open), Optional.of(acknowledged));
        when(alerts.acknowledge(any(), any(), any(), any(), any())).thenReturn(true);
        AlertService service = new AlertService(alerts, views, messages, Clock.fixed(NOW.plusSeconds(5), ZoneOffset.UTC));

        Alert response = service.acknowledge(reader(Role.OPERATOR), opened.id(), AlertAcknowledgement.NONE);

        assertThat(response.status()).isEqualTo(AlertStatus.ACKNOWLEDGED);
        assertThat(response.type()).isEqualTo(AlertType.SAFETY);
        assertThat(response.raisedBy()).isEqualTo(new Alert.ActorView(PASSENGER, "PASSENGER", null));
        // Hors transaction, le message de la création est parti aussitôt ; le dernier est celui de l'accusé.
        assertThat(lastSent().type()).isEqualTo("ALERT_UPDATED");
        assertThat(((AlertData) lastSent().data()).alert()).isEqualTo(response);
    }

    // ---------------------------------------------------------------- données personnelles

    @Test
    void noNameCoordinateNorAccountInToString() {
        registryKnowsPeople();
        OpenedSafetyAlert opened = registry.openSafetyAlert(opening(Role.PASSENGER, POINT));
        StoredAlert stored = stored(written);
        Alert alert = views.view(stored);

        String printed = String.join(
                " ",
                opening(Role.PASSENGER, POINT).toString(),
                opened.toString(),
                written.toString(),
                stored.toString(),
                alert.toString(),
                new AlertData(alert).toString(),
                alert.passenger().toString());

        assertThat(printed)
                .contains(RIDE.toString(), opened.id().toString())
                .doesNotContain(DRIVER_FIRST, DRIVER_LAST, PASSENGER_FIRST, PASSENGER_LAST)
                .doesNotContain("5671234", "2781234", PASSENGER_PHONE, "770009901");
    }

    // ---------------------------------------------------------------- outils

    private static SafetyAlertOpening opening(Role raisedBy, GeoPoint position) {
        UUID author = raisedBy == Role.DRIVER ? DRIVER : PASSENGER;
        return new SafetyAlertOpening(RIDE, VEHICLE, DRIVER, SHIFT, PASSENGER, author, raisedBy, position);
    }

    /** Registre simulé : garde l'alerte écrite et la relit telle qu'elle est écrite ; personnes connues de l'annuaire. */
    private void registryKnowsPeople() {
        doAnswer(invocation -> {
                    written = invocation.getArgument(0);
                    return null;
                })
                .when(alerts)
                .insertSafety(any(NewSafetyAlert.class));
        when(alerts.find(any(UUID.class))).thenAnswer(invocation -> Optional.of(stored(written)));
        when(fleet.findVehicle(VEHICLE)).thenReturn(
                Optional.of(new Vehicle(
                        VEHICLE, "ZG-SAF-01", "2", "Modèle fictif", 3, 0, VehicleStatus.ACTIVE, null, NOW)));
        when(users.findById(DRIVER)).thenReturn(Optional.of(new DirectoryUser(
                DRIVER, PhoneNumber.of("+221770009901"), DRIVER_FIRST, DRIVER_LAST, null, Set.of(Role.DRIVER), true,
                null)));
        when(users.findById(PASSENGER)).thenReturn(Optional.of(new DirectoryUser(
                PASSENGER, PhoneNumber.of(PASSENGER_PHONE), PASSENGER_FIRST, PASSENGER_LAST, null,
                Set.of(Role.PASSENGER), true, null)));
    }

    private static StoredAlert stored(NewSafetyAlert alert) {
        return new StoredAlert(alert.id(), AlertType.SAFETY, AlertStatus.OPEN, alert.vehicleId(), alert.driverId(),
                alert.shiftId(), alert.rideId(), alert.position(), alert.positionRecordedAt(), alert.createdAt(), null,
                null, null, null, null, null, alert.safety());
    }

    private static AlertReader reader(Role role) {
        return new AlertReader(UUID.randomUUID(), Set.of(role));
    }

    private RealtimeMessage sent() {
        ArgumentCaptor<Object> captured = ArgumentCaptor.forClass(Object.class);
        verify(broker).convertAndSend(eq("/topic/alerts"), captured.capture());
        return (RealtimeMessage) captured.getValue();
    }

    /** Dernier message envoyé sur {@code /topic/alerts}. */
    private RealtimeMessage lastSent() {
        ArgumentCaptor<Object> captured = ArgumentCaptor.forClass(Object.class);
        verify(broker, atLeastOnce()).convertAndSend(eq("/topic/alerts"), captured.capture());
        return (RealtimeMessage) captured.getValue();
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
