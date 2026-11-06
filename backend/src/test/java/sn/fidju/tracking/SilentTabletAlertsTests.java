package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.AlertRepository.NewTabletSilentAlert;
import sn.fidju.tracking.PositionRepository.LatestPosition;

/**
 * Détection de la tablette silencieuse ({@link SilentTabletAlerts#detect()}) et fermeture, dépôts et gestionnaire de
 * transactions simulés, sans base.
 */
class SilentTabletAlertsTests {

    private static final Instant NOW = Instant.parse("2026-11-06T10:00:00Z");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000d001");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000d002");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-00000000d003");
    private static final UUID ALERT = UUID.fromString("0190d0a0-0000-7000-8000-00000000d004");

    private final ShiftQueries shifts = mock(ShiftQueries.class);
    private final PositionRepository positions = mock(PositionRepository.class);
    private final AlertRepository alerts = mock(AlertRepository.class);
    private final IdGenerator ids = mock(IdGenerator.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private SilentTabletAlerts detector(Integer thresholdSeconds) {
        when(ids.newId()).thenReturn(ALERT);
        return new SilentTabletAlerts(
                shifts,
                positions,
                alerts,
                new TrackingProperties(null, thresholdSeconds),
                ids,
                Clock.fixed(NOW, ZoneOffset.UTC),
                transactionManager);
    }

    private void openShiftStartedSecondsAgo(long seconds) {
        when(shifts.openShifts())
                .thenReturn(List.of(new ShiftPeriod(SHIFT, DRIVER, VEHICLE, NOW.minusSeconds(seconds), null)));
    }

    @Test
    void withoutThresholdNothingIsReadNorCreated() {
        assertThat(detector(null).detect()).isZero();

        verifyNoInteractions(shifts, positions, alerts, transactionManager);
    }

    /**
     * Une transaction courte par service ouvert, et dans chacune le verrou du véhicule avant la lecture de la dernière
     * réception et avant l'insertion ; le compte des alertes créées porte sur toute la passe.
     */
    @Test
    void eachOpenShiftIsExaminedInItsOwnTransactionUnderItsVehicleLock() {
        UUID otherVehicle = UUID.fromString("0190d0a0-0000-7000-8000-00000000d011");
        UUID otherShift = UUID.fromString("0190d0a0-0000-7000-8000-00000000d013");
        UUID thirdVehicle = UUID.fromString("0190d0a0-0000-7000-8000-00000000d021");
        UUID thirdShift = UUID.fromString("0190d0a0-0000-7000-8000-00000000d023");
        Instant startedAt = NOW.minusSeconds(3600);
        when(shifts.openShifts()).thenReturn(List.of(
                new ShiftPeriod(SHIFT, DRIVER, VEHICLE, startedAt, null),
                new ShiftPeriod(otherShift, DRIVER, otherVehicle, startedAt, null),
                new ShiftPeriod(thirdShift, DRIVER, thirdVehicle, startedAt, null)));
        when(positions.lastReceivedOfShift(VEHICLE, SHIFT, startedAt)).thenReturn(Optional.empty());
        when(positions.lastReceivedOfShift(otherVehicle, otherShift, startedAt))
                .thenReturn(Optional.of(NOW.minusSeconds(10)));
        when(positions.lastReceivedOfShift(thirdVehicle, thirdShift, startedAt)).thenReturn(Optional.empty());
        when(positions.findLatestOnDuty(anyCollection())).thenReturn(Map.of());
        when(alerts.insertTabletSilent(any())).thenReturn(true);

        assertThat(detector(120).detect()).isEqualTo(2);

        verify(transactionManager, times(3)).getTransaction(any());
        verify(transactionManager, times(3)).commit(any());
        InOrder order = inOrder(transactionManager, alerts, positions);
        for (UUID vehicle : List.of(VEHICLE, otherVehicle, thirdVehicle)) {
            order.verify(transactionManager).getTransaction(any());
            order.verify(alerts).lockTabletSilent(vehicle);
            order.verify(positions).lastReceivedOfShift(eq(vehicle), any(), any());
            if (!vehicle.equals(otherVehicle)) {
                order.verify(alerts).insertTabletSilent(argThat(alert -> alert.vehicleId().equals(vehicle)));
            }
            order.verify(transactionManager).commit(any());
        }
        verify(alerts, never()).insertTabletSilent(argThat(alert -> alert.vehicleId().equals(otherVehicle)));
    }

    /** La fermeture prend le verrou du véhicule avant de chercher l'alerte à fermer. */
    @Test
    void resolutionTakesTheVehicleLockBeforeLookingForTheAlert() {
        when(alerts.resolveTabletSilent(VEHICLE, NOW)).thenReturn(List.of(ALERT));

        detector(120).resolveOnPositions(VEHICLE, NOW);

        InOrder order = inOrder(alerts);
        order.verify(alerts).lockTabletSilent(VEHICLE);
        order.verify(alerts).resolveTabletSilent(VEHICLE, NOW);
        verifyNoInteractions(transactionManager);
    }

    @Test
    void theLockKeyIsTheDocumentedHashOfTheVehicle() {
        assertThat(AlertRepository.tabletSilentLockKey(VEHICLE)).isEqualTo(VEHICLE.hashCode());
        assertThat(AlertRepository.TABLET_SILENT_LOCK_NAMESPACE).isPositive();
    }

    @Test
    void withoutOpenShiftNoAlert() {
        when(shifts.openShifts()).thenReturn(List.of());

        assertThat(detector(120).detect()).isZero();

        verify(alerts, never()).insertTabletSilent(any());
    }

    @Test
    void aShiftWithinTheThresholdRaisesNoAlert() {
        openShiftStartedSecondsAgo(3600);
        when(positions.lastReceivedOfShift(VEHICLE, SHIFT, NOW.minusSeconds(3600)))
                .thenReturn(Optional.of(NOW.minusSeconds(120)));

        assertThat(detector(120).detect()).isZero();

        verify(alerts, never()).insertTabletSilent(any());
    }

    @Test
    void aSilentShiftRaisesAnAlertWithTheLastKnownPosition() {
        openShiftStartedSecondsAgo(3600);
        Instant lastReceived = NOW.minusSeconds(121);
        when(positions.lastReceivedOfShift(VEHICLE, SHIFT, NOW.minusSeconds(3600)))
                .thenReturn(Optional.of(lastReceived));
        GeoPoint point = new GeoPoint(12.56, -16.27);
        when(positions.findLatestOnDuty(anyCollection())).thenReturn(Map.of(VEHICLE, new LatestPosition(
                VEHICLE, PositionSource.TABLET, NOW.minusSeconds(125), lastReceived, point, null, null, null)));
        when(alerts.insertTabletSilent(any())).thenReturn(true);

        assertThat(detector(120).detect()).isEqualTo(1);

        ArgumentCaptor<NewTabletSilentAlert> created = ArgumentCaptor.forClass(NewTabletSilentAlert.class);
        verify(alerts).insertTabletSilent(created.capture());
        assertThat(created.getValue()).isEqualTo(new NewTabletSilentAlert(
                ALERT, VEHICLE, DRIVER, SHIFT, NOW.minusSeconds(3600), lastReceived, point, NOW.minusSeconds(125),
                NOW));
    }

    @Test
    void withoutAnyPositionTheShiftOpeningIsTheReferenceAndTheAlertHasNoPosition() {
        openShiftStartedSecondsAgo(121);
        when(positions.lastReceivedOfShift(any(), any(), any())).thenReturn(Optional.empty());
        when(positions.findLatestOnDuty(anyCollection())).thenReturn(Map.of());
        when(alerts.insertTabletSilent(any())).thenReturn(true);

        assertThat(detector(120).detect()).isEqualTo(1);

        ArgumentCaptor<NewTabletSilentAlert> created = ArgumentCaptor.forClass(NewTabletSilentAlert.class);
        verify(alerts).insertTabletSilent(created.capture());
        assertThat(created.getValue().silentSince()).isEqualTo(NOW.minusSeconds(121));
        assertThat(created.getValue().position()).isNull();
        assertThat(created.getValue().positionRecordedAt()).isNull();
    }

    @Test
    void anAlreadyOpenAlertIsNotCountedTwice() {
        openShiftStartedSecondsAgo(3600);
        when(positions.lastReceivedOfShift(any(), any(), any())).thenReturn(Optional.empty());
        when(positions.findLatestOnDuty(anyCollection())).thenReturn(Map.of());
        // Index unique partiel : l'insertion est sans effet quand une alerte non résolue existe déjà.
        when(alerts.insertTabletSilent(any())).thenReturn(false);

        assertThat(detector(120).detect()).isZero();
    }
}
