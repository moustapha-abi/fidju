package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.account.UserDirectory;
import sn.fidju.fleet.FleetErrorCode;
import sn.fidju.fleet.FleetException;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.MaintenancePlanService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;
import sn.fidju.shared.RealtimeMessage;
import sn.fidju.shared.TestRealtimePublishers;
import sn.fidju.tracking.AlertEscalations.Claim;
import sn.fidju.tracking.AlertMessages.AlertData;
import sn.fidju.tracking.AlertRepository.EscalationState;
import sn.fidju.tracking.AlertRepository.Safety;
import sn.fidju.tracking.AlertRepository.StoredAlert;

/**
 * Escalade par SMS d'une alerte {@code SAFETY}, côté registre (L1-SAF-01, partie 2b-2b), sans base : verrou et statut
 * ({@code claim}), heure d'envoi posée à l'heure du serveur, {@code ALERT_UPDATED} avec {@code escalatedBySmsAt}, vue du
 * contrat. Vrai {@link sn.fidju.shared.RealtimePublisher} sur un courtier simulé.
 */
class SafetyAlertEscalationsTests {

    private static final Instant NOW = Instant.parse("2026-11-27T10:00:00.123456Z");
    private static final Instant SERVER_TIME = Instant.parse("2026-11-27T10:00:00.123Z");
    private static final Instant CREATED = Instant.parse("2026-11-27T09:50:00Z");
    private static final UUID ALERT = UUID.fromString("0190d0a0-0000-7000-8000-00000000d101");
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-00000000d102");
    private static final UUID AUTHOR = UUID.fromString("0190d0a0-0000-7000-8000-00000000d103");

    private final SimpMessagingTemplate broker = mock(SimpMessagingTemplate.class);
    private final AlertRepository alerts = mock(AlertRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final FleetService fleet = mock(FleetService.class);
    private final AlertViews views =
            new AlertViews(mock(FleetService.class), mock(MaintenancePlanService.class), mock(UserDirectory.class));
    private final AlertMessages messages = new AlertMessages(TestRealtimePublishers.of(broker, clock), alerts, views);
    private final SafetyAlertEscalations escalations = new SafetyAlertEscalations(alerts, messages, fleet, clock);

    @AfterEach
    void closeSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ---------------------------------------------------------------- claim

    @Test
    void anOpenAlertWithoutSendingTimeIsAwaitingItsSms() {
        when(alerts.lockSafetyForEscalation(ALERT)).thenReturn(Optional.of(new EscalationState(AlertStatus.OPEN, null)));

        assertThat(escalations.claim(ALERT)).isEqualTo(Claim.AWAITING);
    }

    @Test
    void anAcknowledgedOrResolvedAlertIsClosed() {
        when(alerts.lockSafetyForEscalation(ALERT))
                .thenReturn(Optional.of(new EscalationState(AlertStatus.ACKNOWLEDGED, null)))
                .thenReturn(Optional.of(new EscalationState(AlertStatus.RESOLVED, null)));

        assertThat(escalations.claim(ALERT)).isEqualTo(Claim.CLOSED);
        assertThat(escalations.claim(ALERT)).isEqualTo(Claim.CLOSED);
    }

    @Test
    void anAlertAlreadyEscalatedIsClosed() {
        when(alerts.lockSafetyForEscalation(ALERT))
                .thenReturn(Optional.of(new EscalationState(AlertStatus.OPEN, SERVER_TIME)));

        assertThat(escalations.claim(ALERT)).isEqualTo(Claim.CLOSED);
    }

    @Test
    void anAlertLockedByAnotherTransactionOrUnknownIsUnavailable() {
        when(alerts.lockSafetyForEscalation(ALERT)).thenReturn(Optional.empty());

        assertThat(escalations.claim(ALERT)).isEqualTo(Claim.UNAVAILABLE);
    }

    // ---------------------------------------------------------------- numéro de flotte

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000d104");

    private static Vehicle vehicle(String fleetNumber) {
        return new Vehicle(VEHICLE, "ZG-001-A", fleetNumber, "Modele fictif", 3, 0, VehicleStatus.ACTIVE, null, CREATED);
    }

    @Test
    void theFleetNumberIsThatOfTheVehicleOfTheAlert() {
        when(alerts.findSafetyVehicleId(ALERT)).thenReturn(Optional.of(VEHICLE));
        when(fleet.getVehicle(VEHICLE)).thenReturn(vehicle("07"));

        assertThat(escalations.fleetNumber(ALERT)).contains("07");
    }

    @Test
    void anAlertWithoutVehicleHasNoFleetNumberAndTheVehicleIsNotRead() {
        when(alerts.findSafetyVehicleId(ALERT)).thenReturn(Optional.empty());

        assertThat(escalations.fleetNumber(ALERT)).isEmpty();
        verify(fleet, never()).getVehicle(any());
    }

    @Test
    void aMissingOrBlankFleetNumberGivesNothing() {
        when(alerts.findSafetyVehicleId(ALERT)).thenReturn(Optional.of(VEHICLE));
        when(fleet.getVehicle(VEHICLE)).thenReturn(vehicle(null)).thenReturn(vehicle("")).thenReturn(vehicle("   "));

        assertThat(escalations.fleetNumber(ALERT)).isEmpty();
        assertThat(escalations.fleetNumber(ALERT)).isEmpty();
        assertThat(escalations.fleetNumber(ALERT)).isEmpty();
    }

    @Test
    void aVanishedVehicleGivesNothingButAnotherFailureIsNotHidden() {
        when(alerts.findSafetyVehicleId(ALERT)).thenReturn(Optional.of(VEHICLE));
        FleetException notFound = mock(FleetException.class);
        when(notFound.code()).thenReturn(FleetErrorCode.RESOURCE_NOT_FOUND);
        FleetException other = mock(FleetException.class);
        when(other.code()).thenReturn(FleetErrorCode.VALIDATION_ERROR);
        when(fleet.getVehicle(VEHICLE)).thenThrow(notFound).thenThrow(other);

        assertThat(escalations.fleetNumber(ALERT)).isEmpty();
        assertThatThrownBy(() -> escalations.fleetNumber(ALERT)).isSameAs(other);
    }

    // ---------------------------------------------------------------- envoi marqué

    @Test
    void theSendingTimeIsTheServerTimeTruncatedToTheMillisecondAndNothingIsPublished() {
        when(alerts.markEscalatedBySms(any(), any())).thenReturn(true);

        escalations.markEscalatedBySms(ALERT);

        verify(alerts).markEscalatedBySms(ALERT, SERVER_TIME);
        // Ni relecture de l'alerte ni message : la vue (véhicule, chauffeur) ne doit pas condamner la transaction de l'envoi.
        verify(alerts, never()).find(any());
        verify(broker, never()).convertAndSend(any(String.class), any(Object.class));
    }

    @Test
    void nothingIsPublishedWhenTheSendingTimeCouldNotBeSet() {
        when(alerts.markEscalatedBySms(any(), any())).thenReturn(false);

        assertThatThrownBy(() -> escalations.markEscalatedBySms(ALERT)).isInstanceOf(IllegalStateException.class);

        verify(broker, never()).convertAndSend(any(String.class), any(Object.class));
    }

    @Test
    void publishEscalatedPublishesAlertUpdatedWithTheSendingTime() {
        when(alerts.find(ALERT)).thenReturn(Optional.of(stored(SERVER_TIME)));

        escalations.publishEscalated(ALERT);

        ArgumentCaptor<Object> captured = ArgumentCaptor.forClass(Object.class);
        verify(broker).convertAndSend(eq("/topic/alerts"), captured.capture());
        RealtimeMessage message = (RealtimeMessage) captured.getValue();
        assertThat(message.type()).isEqualTo("ALERT_UPDATED");
        Alert view = ((AlertData) message.data()).alert();
        assertThat(view.id()).isEqualTo(ALERT);
        assertThat(view.type()).isEqualTo(AlertType.SAFETY);
        assertThat(view.escalatedBySmsAt()).isEqualTo(SERVER_TIME);
        verify(alerts, never()).markEscalatedBySms(any(), any());
    }

    @Test
    void publishEscalatedPublishesNothingForAnUnknownAlert() {
        when(alerts.find(ALERT)).thenReturn(Optional.empty());

        escalations.publishEscalated(ALERT);

        verify(broker, never()).convertAndSend(any(String.class), any(Object.class));
    }

    // ---------------------------------------------------------------- vue du contrat

    @Test
    void theViewCarriesTheSendingTimeOfASafetyAlertAndNullBeforeAndForOtherTypes() {
        assertThat(views.view(stored(SERVER_TIME)).escalatedBySmsAt()).isEqualTo(SERVER_TIME);
        assertThat(views.view(stored(null)).escalatedBySmsAt()).isNull();
        StoredAlert other = new StoredAlert(UUID.randomUUID(), AlertType.TABLET_SILENT, AlertStatus.OPEN, null, null,
                null, null, null, null, CREATED, null, null, null, null, null, null);
        assertThat(views.view(other).escalatedBySmsAt()).isNull();
    }

    @Test
    void theViewRenderedToTheRaiserCarriesItToo() {
        assertThat(views.raiserView(stored(SERVER_TIME)).escalatedBySmsAt()).isEqualTo(SERVER_TIME);
    }

    private static StoredAlert stored(Instant escalatedBySmsAt) {
        return new StoredAlert(ALERT, AlertType.SAFETY, AlertStatus.OPEN, null, null, null, RIDE, null, null, CREATED,
                null, null, null, null, null, null, new Safety(AUTHOR, "PASSENGER", null, escalatedBySmsAt));
    }
}
