package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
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
import sn.fidju.shared.PhoneNumber;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.shared.TestRealtimePublishers;
import sn.fidju.tracking.AlertMessages.AlertData;
import sn.fidju.tracking.AlertRepository.MaintenanceDue;
import sn.fidju.tracking.AlertRepository.StoredAlert;

/**
 * {@code ALERT_RAISED} et {@code ALERT_UPDATED} sur {@code /topic/alerts} et {@code /topic/alerts/driver-activity}
 * ({@code docs/api/websocket.md}, sections 3.3 et 3.8), sans base : destination selon le type, contenu égal à la vue de
 * {@code getAlert}, envoi après la validation seulement, rien après une annulation, {@code toString} masqué.
 *
 * <p>Vrai {@link sn.fidju.shared.RealtimePublisher} sur un courtier simulé ; la synchronisation des transactions est
 * ouverte et close à la main, comme le ferait le gestionnaire de transactions. Noms, numéro et coordonnées fictifs.
 */
class AlertMessagesTests {

    private static final Instant AT = Instant.parse("2026-11-08T09:00:00Z");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000f101");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000f201");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-00000000f301");
    private static final UUID PLAN = UUID.fromString("0190d0a0-0000-7000-8000-00000000f401");
    private static final UUID ACKNOWLEDGER = UUID.fromString("0190d0a0-0000-7000-8000-00000000f501");
    private static final GeoPoint POINT = new GeoPoint(12.5671234, -16.2781234);
    private static final String COMMENT = "Commentaire fictif";

    private final SimpMessagingTemplate broker = mock(SimpMessagingTemplate.class);
    private final AlertRepository alerts = mock(AlertRepository.class);
    private final FleetService fleet = mock(FleetService.class);
    private final MaintenancePlanService plans = mock(MaintenancePlanService.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final AlertViews views = new AlertViews(fleet, plans, users);
    private final AlertMessages messages = new AlertMessages(
            TestRealtimePublishers.of(broker, Clock.fixed(AT, ZoneOffset.UTC)), alerts, views);
    private final AlertService service =
            new AlertService(alerts, views, messages, Clock.fixed(AT.plusSeconds(60), ZoneOffset.UTC));

    @AfterEach
    void closeSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ---------------------------------------------------------------- destination selon le type

    @ParameterizedTest
    @EnumSource(value = AlertType.class, names = {"TABLET_SILENT", "OUT_OF_ZONE", "SAFETY", "MAINTENANCE_DUE",
            "HELD_SAFETY_ALERT"})
    void theAlertsOfTheBackOfficeGoToTopicAlerts(AlertType type) {
        assertThat(AlertMessages.destination(type)).contains("/topic/alerts");
    }

    @Test
    void theDriverLicenseAlertGoesToDriverRecordsOnly() {
        assertThat(AlertMessages.destination(AlertType.DRIVER_LICENSE_EXPIRING))
                .contains("/topic/alerts/driver-records");
    }

    /** Types de la section 3.8 pas encore produits : jamais {@code /topic/alerts}. */
    @ParameterizedTest
    @EnumSource(value = AlertType.class, names = {"OFF_DUTY_MOVEMENT", "OFF_SCHEDULE_SHIFT"})
    void theRestrictedAlertsAreNeverPublished(AlertType type) {
        assertThat(AlertMessages.destination(type)).isEmpty();
        StoredAlert restricted = stored(type, AlertStatus.ACKNOWLEDGED);
        when(alerts.find(restricted.id())).thenReturn(Optional.of(restricted));

        outsideATransaction(() -> {
            messages.raised(restricted.id());
            messages.updated(restricted.id());
            messages.updated(AlertViews.view(restricted, null, null, null));
        });

        verifyNoInteractions(broker);
        // Rien n'est lu pour un type non publié : ni véhicule, ni chauffeur, ni plan.
        verifyNoInteractions(fleet, users, plans);
    }

    /**
     * Ce qui passe sur une destination est vu par REST de chacun de ses abonnés admis (section 4) : le courtier ne
     * filtre pas par rôle, rien n'est publié qu'un de ces rôles ne verrait pas par {@code getAlert}.
     */
    @Test
    void everyPublishedTypeIsVisibleToEverySubscriberOfItsDestination() {
        Map<String, Set<Role>> subscribers = Map.of(
                "/topic/alerts", Set.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN),
                "/topic/alerts/driver-activity", Set.of(Role.FLEET_MANAGER),
                "/topic/alerts/driver-records", Set.of(Role.FLEET_MANAGER, Role.ADMIN));
        for (AlertType type : AlertType.values()) {
            AlertMessages.destination(type).ifPresent(destination -> {
                for (Role role : subscribers.get(destination)) {
                    assertThat(AlertVisibility.isVisible(type, Set.of(role))).as(type + " / " + role).isTrue();
                }
            });
        }
    }

    // ---------------------------------------------------------------- activité des chauffeurs (section 3.8)

    @Test
    void theHeldDriverActionsAlertGoesToDriverActivityOnlyAfterTheCommit() {
        StoredAlert held = stored(AlertType.HELD_DRIVER_ACTIONS, AlertStatus.OPEN);
        knownVehicleAndDriver();
        when(alerts.find(held.id())).thenReturn(Optional.of(held));
        TransactionSynchronizationManager.initSynchronization();

        messages.raised(held.id());
        messages.updated(held.id());
        messages.updated(views.view(held));
        verify(broker, never()).convertAndSend(anyString(), any(Object.class));
        complete(true);

        ArgumentCaptor<Object> captured = ArgumentCaptor.forClass(Object.class);
        verify(broker, times(3)).convertAndSend(eq("/topic/alerts/driver-activity"), captured.capture());
        verify(broker, never()).convertAndSend(eq("/topic/alerts"), any(Object.class));
        assertThat(captured.getAllValues())
                .extracting(value -> ((RealtimeMessage) value).type())
                .containsExactly("ALERT_RAISED", "ALERT_UPDATED", "ALERT_UPDATED");
        assertThat(((AlertData) ((RealtimeMessage) captured.getValue()).data()).alert())
                .isEqualTo(service.get(reader(Role.FLEET_MANAGER), held.id()));
    }

    // ---------------------------------------------------------------- contenu

    @Test
    void aSilentTabletIsRaisedWithTheViewOfGetAlert() {
        StoredAlert silent = stored(AlertType.TABLET_SILENT, AlertStatus.OPEN);
        knownVehicleAndDriver();
        when(alerts.find(silent.id())).thenReturn(Optional.of(silent));

        outsideATransaction(() -> messages.raised(silent.id()));

        RealtimeMessage message = sent();
        assertThat(message.type()).isEqualTo("ALERT_RAISED");
        assertThat(message.messageId().version()).isEqualTo(7);
        assertThat(message.sentAt()).isEqualTo(AT);
        Alert alert = ((AlertData) message.data()).alert();
        // Exactement la vue de getAlert, pour n'importe quel rôle de lecture.
        assertThat(alert).isEqualTo(service.get(reader(Role.SUPPORT), silent.id()));
        assertThat(alert.type()).isEqualTo(AlertType.TABLET_SILENT);
        assertThat(alert.position()).isEqualTo(POINT);
        assertThat(alert.driver().firstName()).isEqualTo("Awa");
        assertThat(alert.vehicle().plateNumber()).isEqualTo("ZG-AL-01");
    }

    @Test
    void anAcknowledgedOrResolvedAlertIsUpdatedWithTheViewOfGetAlert() {
        knownVehicleAndDriver();
        for (AlertStatus status : Set.of(AlertStatus.ACKNOWLEDGED, AlertStatus.RESOLVED)) {
            StoredAlert changed = stored(AlertType.TABLET_SILENT, status);
            when(alerts.find(changed.id())).thenReturn(Optional.of(changed));

            outsideATransaction(() -> messages.updated(changed.id()));

            ArgumentCaptor<Object> captured = ArgumentCaptor.forClass(Object.class);
            verify(broker, atLeastOnce()).convertAndSend(eq("/topic/alerts"), captured.capture());
            RealtimeMessage message = (RealtimeMessage) captured.getValue();
            assertThat(message.type()).isEqualTo("ALERT_UPDATED");
            assertThat(((AlertData) message.data()).alert())
                    .isEqualTo(service.get(reader(Role.OPERATOR), changed.id()))
                    .extracting(Alert::status)
                    .isEqualTo(status);
        }
    }

    /** Entretien dû : libellé actuel du plan, comme {@code getAlert} (contrat 3.6.0). */
    @Test
    void aMaintenanceDueAlertCarriesTheCurrentLabelOfThePlan() {
        StoredAlert due = new StoredAlert(UUID.randomUUID(), AlertType.MAINTENANCE_DUE, AlertStatus.OPEN, VEHICLE, null,
                null, null, null, null, AT, null, null, null, null, null,
                new MaintenanceDue(PLAN, 5_000L, LocalDate.parse("2026-12-01"), null));
        knownVehicleAndDriver();
        when(plans.planLabels(anyCollection())).thenReturn(Map.of(PLAN, "Vidange"));
        when(alerts.find(due.id())).thenReturn(Optional.of(due));

        outsideATransaction(() -> messages.raised(due.id()));

        Alert alert = ((AlertData) sent().data()).alert();
        assertThat(alert).isEqualTo(service.get(reader(Role.FLEET_MANAGER), due.id()));
        assertThat(alert.maintenancePlanLabel()).isEqualTo("Vidange");
        assertThat(alert.dueOdometerKm()).isEqualTo(5_000L);
    }

    /** Alerte introuvable (jamais le cas dans la transaction qui l'écrit) : rien n'est publié. */
    @Test
    void anUnknownAlertIsNotPublished() {
        UUID unknown = UUID.randomUUID();
        when(alerts.find(unknown)).thenReturn(Optional.empty());

        outsideATransaction(() -> {
            messages.raised(unknown);
            messages.updated(unknown);
        });

        verifyNoInteractions(broker);
    }

    // ---------------------------------------------------------------- après validation

    @Test
    void theMessageIsSentOnlyAfterTheCommit() {
        StoredAlert silent = stored(AlertType.TABLET_SILENT, AlertStatus.OPEN);
        knownVehicleAndDriver();
        when(alerts.find(silent.id())).thenReturn(Optional.of(silent));
        TransactionSynchronizationManager.initSynchronization();

        messages.raised(silent.id());
        verify(broker, never()).convertAndSend(anyString(), any(Object.class));

        complete(true);

        assertThat(sent().type()).isEqualTo("ALERT_RAISED");
    }

    @Test
    void nothingIsSentWhenTheTransactionIsRolledBack() {
        StoredAlert silent = stored(AlertType.TABLET_SILENT, AlertStatus.RESOLVED);
        knownVehicleAndDriver();
        when(alerts.find(silent.id())).thenReturn(Optional.of(silent));
        TransactionSynchronizationManager.initSynchronization();

        messages.updated(silent.id());
        messages.updated(AlertViews.view(silent, null, null, null));
        complete(false);

        verify(broker, never()).convertAndSend(anyString(), any(Object.class));
    }

    /** Accusé de réception : {@code ALERT_UPDATED} avec la réponse même, après la validation seulement. */
    @Test
    void anAcknowledgementIsPublishedAfterTheCommitWithTheResponse() {
        StoredAlert open = stored(AlertType.TABLET_SILENT, AlertStatus.OPEN);
        StoredAlert acknowledged = stored(open.id(), AlertType.TABLET_SILENT, AlertStatus.ACKNOWLEDGED);
        knownVehicleAndDriver();
        when(alerts.find(open.id())).thenReturn(Optional.of(open), Optional.of(acknowledged));
        when(alerts.acknowledge(any(), any(), any(), any(), any())).thenReturn(true);
        TransactionSynchronizationManager.initSynchronization();

        Alert response = service.acknowledge(reader(Role.OPERATOR), open.id(), AlertAcknowledgement.of(COMMENT));
        verify(broker, never()).convertAndSend(anyString(), any(Object.class));
        complete(true);

        RealtimeMessage message = sent();
        assertThat(message.type()).isEqualTo("ALERT_UPDATED");
        assertThat(((AlertData) message.data()).alert()).isEqualTo(response);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void theContentOfAMessageDoesNotPrintNamesCoordinatesNorComment() {
        knownVehicleAndDriver();
        StoredAlert acknowledged = stored(AlertType.TABLET_SILENT, AlertStatus.ACKNOWLEDGED);

        String printed = new AlertData(views.view(acknowledged)).toString();

        assertThat(printed)
                .contains(acknowledged.id().toString())
                .doesNotContain("Awa")
                .doesNotContain("Diatta")
                .doesNotContain("770009901")
                .doesNotContain("12.567")
                .doesNotContain("16.278")
                .doesNotContain(COMMENT);
    }

    // ---------------------------------------------------------------- outils

    private void knownVehicleAndDriver() {
        when(fleet.findVehicle(VEHICLE)).thenReturn(
                Optional.of(new Vehicle(
                        VEHICLE, "ZG-AL-01", "2", "Modèle fictif", 3, 0, VehicleStatus.ACTIVE, null, AT)));
        when(users.findById(DRIVER)).thenReturn(Optional.of(new DirectoryUser(
                DRIVER, PhoneNumber.of("+221770009901"), "Awa", "Diatta", null, Set.of(Role.DRIVER), true, null)));
    }

    private static AlertReader reader(Role role) {
        return new AlertReader(UUID.randomUUID(), Set.of(role));
    }

    private static StoredAlert stored(AlertType type, AlertStatus status) {
        return stored(UUID.randomUUID(), type, status);
    }

    /** Alerte avec véhicule, chauffeur, service et position ; accusée avec un commentaire, close à l'heure fixe. */
    private static StoredAlert stored(UUID id, AlertType type, AlertStatus status) {
        boolean acknowledged = status != AlertStatus.OPEN;
        return new StoredAlert(id, type, status, VEHICLE, DRIVER, SHIFT, null, POINT, AT.minusSeconds(400),
                AT.minusSeconds(60), acknowledged ? AT.minusSeconds(30) : null, acknowledged ? ACKNOWLEDGER : null,
                acknowledged ? "OPERATOR" : null, acknowledged ? COMMENT : null,
                status == AlertStatus.RESOLVED ? AT : null, null);
    }

    private RealtimeMessage sent() {
        ArgumentCaptor<Object> captured = ArgumentCaptor.forClass(Object.class);
        verify(broker).convertAndSend(eq("/topic/alerts"), captured.capture());
        return (RealtimeMessage) captured.getValue();
    }

    /** Hors transaction, le publicateur envoie aussitôt : utile pour lire le contenu. */
    private static void outsideATransaction(Runnable action) {
        assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isFalse();
        action.run();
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
