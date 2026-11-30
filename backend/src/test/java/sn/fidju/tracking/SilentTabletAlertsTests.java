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
import java.time.Duration;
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
import sn.fidju.driver.OpenShift;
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
    private final AlertMessages messages = mock(AlertMessages.class);
    private final TrackingSettingsStore settings = mock(TrackingSettingsStore.class);

    /** Délai saisi dans les paramètres de suivi ({@code null} : jamais saisis). */
    private void thresholdEntered(Integer thresholdSeconds) {
        when(settings.silentTabletThreshold())
                .thenReturn(Optional.ofNullable(thresholdSeconds).map(Duration::ofSeconds));
    }

    private SilentTabletAlerts detector(Integer thresholdSeconds) {
        thresholdEntered(thresholdSeconds);
        when(ids.newId()).thenReturn(ALERT);
        return new SilentTabletAlerts(
                shifts,
                positions,
                alerts,
                settings,
                ids,
                Clock.fixed(NOW, ZoneOffset.UTC),
                transactionManager,
                messages);
    }

    private void openShiftStartedSecondsAgo(long seconds) {
        when(shifts.openShifts())
                .thenReturn(List.of(new ShiftPeriod(SHIFT, DRIVER, VEHICLE, NOW.minusSeconds(seconds), null)));
        stillOpen(SHIFT, DRIVER, VEHICLE, NOW.minusSeconds(seconds));
    }

    /** Revalidation sous verrou : le service est toujours le service ouvert de son chauffeur. */
    private void stillOpen(UUID shift, UUID driver, UUID vehicle, Instant startedAt) {
        when(shifts.lockOpenShiftOfDriver(driver))
                .thenReturn(Optional.of(new OpenShift(shift, driver, vehicle, startedAt, null)));
    }

    @Test
    void withoutThresholdNothingIsReadNorCreated() {
        assertThat(detector(null).detect()).isZero();

        verifyNoInteractions(shifts, positions, alerts, transactionManager);
    }

    /**
     * Une transaction courte par service ouvert, et dans chacune, dans cet ordre : le service revalidé sous son verrou de
     * ligne, le verrou du véhicule, la lecture de la dernière réception, l'insertion ; le compte des alertes créées
     * porte sur toute la passe.
     */
    @Test
    void eachOpenShiftIsExaminedInItsOwnTransactionUnderItsShiftThenVehicleLocks() {
        UUID otherVehicle = UUID.fromString("0190d0a0-0000-7000-8000-00000000d011");
        UUID otherDriver = UUID.fromString("0190d0a0-0000-7000-8000-00000000d012");
        UUID otherShift = UUID.fromString("0190d0a0-0000-7000-8000-00000000d013");
        UUID thirdVehicle = UUID.fromString("0190d0a0-0000-7000-8000-00000000d021");
        UUID thirdDriver = UUID.fromString("0190d0a0-0000-7000-8000-00000000d022");
        UUID thirdShift = UUID.fromString("0190d0a0-0000-7000-8000-00000000d023");
        Instant startedAt = NOW.minusSeconds(3600);
        when(shifts.openShifts()).thenReturn(List.of(
                new ShiftPeriod(SHIFT, DRIVER, VEHICLE, startedAt, null),
                new ShiftPeriod(otherShift, otherDriver, otherVehicle, startedAt, null),
                new ShiftPeriod(thirdShift, thirdDriver, thirdVehicle, startedAt, null)));
        stillOpen(SHIFT, DRIVER, VEHICLE, startedAt);
        stillOpen(otherShift, otherDriver, otherVehicle, startedAt);
        stillOpen(thirdShift, thirdDriver, thirdVehicle, startedAt);
        when(positions.lastReceivedOfShift(VEHICLE, SHIFT, startedAt)).thenReturn(Optional.empty());
        when(positions.lastReceivedOfShift(otherVehicle, otherShift, startedAt))
                .thenReturn(Optional.of(NOW.minusSeconds(10)));
        when(positions.lastReceivedOfShift(thirdVehicle, thirdShift, startedAt)).thenReturn(Optional.empty());
        when(positions.findLatestOfShift(any(), any(), any())).thenReturn(Optional.empty());
        when(alerts.insertTabletSilent(any())).thenReturn(true);

        assertThat(detector(120).detect()).isEqualTo(2);

        verify(transactionManager, times(3)).getTransaction(any());
        verify(transactionManager, times(3)).commit(any());
        InOrder order = inOrder(transactionManager, shifts, alerts, positions);
        order.verify(shifts).openShifts();
        Map<UUID, UUID> driverOf = Map.of(VEHICLE, DRIVER, otherVehicle, otherDriver, thirdVehicle, thirdDriver);
        for (UUID vehicle : List.of(VEHICLE, otherVehicle, thirdVehicle)) {
            order.verify(transactionManager).getTransaction(any());
            order.verify(shifts).lockOpenShiftOfDriver(driverOf.get(vehicle));
            order.verify(alerts).lockTabletSilent(vehicle);
            order.verify(positions).lastReceivedOfShift(eq(vehicle), any(), any());
            if (!vehicle.equals(otherVehicle)) {
                order.verify(alerts).insertTabletSilent(argThat(alert -> alert.vehicleId().equals(vehicle)));
            }
            order.verify(transactionManager).commit(any());
        }
        verify(alerts, never()).insertTabletSilent(argThat(alert -> alert.vehicleId().equals(otherVehicle)));
    }

    /**
     * Service fermé entre la lecture des services ouverts et son examen (revue de la PR #203) : la revalidation sous
     * verrou ne le trouve plus ; ni verrou du véhicule, ni lecture de positions, ni alerte. La transaction se termine
     * normalement.
     */
    @Test
    void aShiftClosedSinceTheSnapshotIsSkippedBeforeAnyOtherLockOrRead() {
        openShiftStartedSecondsAgo(3600);
        when(shifts.lockOpenShiftOfDriver(DRIVER)).thenReturn(Optional.empty());

        assertThat(detector(120).detect()).isZero();

        InOrder order = inOrder(transactionManager, shifts);
        order.verify(transactionManager).getTransaction(any());
        order.verify(shifts).lockOpenShiftOfDriver(DRIVER);
        order.verify(transactionManager).commit(any());
        verify(alerts, never()).lockTabletSilent(any());
        verify(alerts, never()).insertTabletSilent(any());
        verifyNoInteractions(positions);
    }

    /**
     * Service remplacé : fermé puis un nouveau service ouvert par le même chauffeur avant l'examen ; l'ancien n'est pas
     * examiné (le nouveau le sera à la passe suivante, avec sa propre ouverture comme référence).
     */
    @Test
    void aShiftReplacedSinceTheSnapshotIsSkipped() {
        openShiftStartedSecondsAgo(3600);
        UUID newShift = UUID.fromString("0190d0a0-0000-7000-8000-00000000d033");
        when(shifts.lockOpenShiftOfDriver(DRIVER))
                .thenReturn(Optional.of(new OpenShift(newShift, DRIVER, VEHICLE, NOW.minusSeconds(10), null)));

        assertThat(detector(120).detect()).isZero();

        verify(alerts, never()).lockTabletSilent(any());
        verify(alerts, never()).insertTabletSilent(any());
        verifyNoInteractions(positions);
    }

    /** Un service sauté n'arrête pas la passe : les services suivants sont examinés. */
    @Test
    void aSkippedShiftDoesNotStopThePass() {
        UUID otherVehicle = UUID.fromString("0190d0a0-0000-7000-8000-00000000d011");
        UUID otherDriver = UUID.fromString("0190d0a0-0000-7000-8000-00000000d012");
        UUID otherShift = UUID.fromString("0190d0a0-0000-7000-8000-00000000d013");
        Instant startedAt = NOW.minusSeconds(3600);
        when(shifts.openShifts()).thenReturn(List.of(
                new ShiftPeriod(SHIFT, DRIVER, VEHICLE, startedAt, null),
                new ShiftPeriod(otherShift, otherDriver, otherVehicle, startedAt, null)));
        when(shifts.lockOpenShiftOfDriver(DRIVER)).thenReturn(Optional.empty());
        stillOpen(otherShift, otherDriver, otherVehicle, startedAt);
        when(positions.lastReceivedOfShift(any(), any(), any())).thenReturn(Optional.empty());
        when(positions.findLatestOfShift(any(), any(), any())).thenReturn(Optional.empty());
        when(alerts.insertTabletSilent(any())).thenReturn(true);

        assertThat(detector(120).detect()).isEqualTo(1);

        verify(alerts, never()).lockTabletSilent(VEHICLE);
        verify(alerts).insertTabletSilent(argThat(alert -> alert.shiftId().equals(otherShift)));
        verify(alerts, times(1)).insertTabletSilent(any());
    }

    /** La fermeture prend le verrou du véhicule avant de chercher l'alerte à fermer. */
    @Test
    void resolutionTakesTheVehicleLockBeforeLookingForTheAlert() {
        when(alerts.resolveTabletSilent(VEHICLE, NOW)).thenReturn(List.of(ALERT));

        detector(120).resolveOnPositions(VEHICLE, NOW);

        InOrder order = inOrder(alerts, messages);
        order.verify(alerts).lockTabletSilent(VEHICLE);
        order.verify(alerts).resolveTabletSilent(VEHICLE, NOW);
        // ALERT_UPDATED de l'alerte close, après la mise à jour, dans la transaction des positions.
        order.verify(messages).updated(ALERT);
        verifyNoInteractions(transactionManager);
    }

    /** Aucune alerte à fermer : aucun message. */
    @Test
    void aResolutionWithoutAlertPublishesNothing() {
        when(alerts.resolveTabletSilent(VEHICLE, NOW)).thenReturn(List.of());

        detector(120).resolveOnPositions(VEHICLE, NOW);

        verifyNoInteractions(messages);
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

    /** Paramètres jamais saisis : aucune alerte, même pour un service ouvert sans aucune position depuis des jours. */
    @Test
    void withoutEnteredSettingsASilentShiftRaisesNoAlert() {
        openShiftStartedSecondsAgo(10 * 24 * 3600);
        SilentTabletAlerts detector = detector(null);

        assertThat(detector.detect()).isZero();

        verify(alerts, never()).insertTabletSilent(any());
    }

    /** Délai saisi : l'alerte naît au-delà de ce délai ; une nouvelle valeur vaut dès la vérification suivante. */
    @Test
    void theEnteredThresholdDecidesAndAChangeAppliesFromTheNextCheck() {
        openShiftStartedSecondsAgo(3600);
        Instant lastReceived = NOW.minusSeconds(200);
        when(positions.lastReceivedOfShift(VEHICLE, SHIFT, NOW.minusSeconds(3600)))
                .thenReturn(Optional.of(lastReceived));
        when(positions.findLatestOfShift(any(), any(), any())).thenReturn(Optional.empty());
        when(alerts.insertTabletSilent(any())).thenReturn(true);
        SilentTabletAlerts detector = detector(null);

        // Jamais saisis : rien.
        assertThat(detector.detect()).isZero();
        // Délai saisi à 300 s : 200 s de silence ne suffisent pas.
        thresholdEntered(300);
        assertThat(detector.detect()).isZero();
        // Délai ramené à 120 s : 200 s de silence dépassent le délai, dès la vérification suivante.
        thresholdEntered(120);
        assertThat(detector.detect()).isEqualTo(1);

        verify(alerts, times(1)).insertTabletSilent(any());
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
    void aSilentShiftRaisesAnAlertWithTheLastPositionOfTheCurrentShift() {
        openShiftStartedSecondsAgo(3600);
        Instant lastReceived = NOW.minusSeconds(121);
        when(positions.lastReceivedOfShift(VEHICLE, SHIFT, NOW.minusSeconds(3600)))
                .thenReturn(Optional.of(lastReceived));
        GeoPoint point = new GeoPoint(0.0021, 0.0031);
        when(positions.findLatestOfShift(VEHICLE, SHIFT, NOW.minusSeconds(3600))).thenReturn(Optional.of(
                new LatestPosition(
                        VEHICLE, PositionSource.TABLET, NOW.minusSeconds(125), lastReceived, point, null, null, null)));
        when(alerts.insertTabletSilent(any())).thenReturn(true);

        assertThat(detector(120).detect()).isEqualTo(1);

        ArgumentCaptor<NewTabletSilentAlert> created = ArgumentCaptor.forClass(NewTabletSilentAlert.class);
        verify(alerts).insertTabletSilent(created.capture());
        assertThat(created.getValue()).isEqualTo(new NewTabletSilentAlert(
                ALERT, VEHICLE, DRIVER, SHIFT, NOW.minusSeconds(3600), lastReceived, point, NOW.minusSeconds(125),
                NOW));
        // Option B (6 novembre 2026) : jamais la dernière position en service du véhicule, tous services confondus.
        verify(positions, never()).findLatestOnDuty(anyCollection());
        // ALERT_RAISED préparé après l'insertion, dans la transaction de la détection.
        InOrder order = inOrder(alerts, messages, transactionManager);
        order.verify(alerts).insertTabletSilent(any());
        order.verify(messages).raised(ALERT);
        order.verify(transactionManager).commit(any());
    }

    @Test
    void withoutAnyPositionTheShiftOpeningIsTheReferenceAndTheAlertHasNoPosition() {
        openShiftStartedSecondsAgo(121);
        when(positions.lastReceivedOfShift(any(), any(), any())).thenReturn(Optional.empty());
        // Le véhicule aurait une position d'un service précédent : elle n'est pas lue pour l'alerte.
        when(positions.findLatestOnDuty(anyCollection())).thenReturn(Map.of(VEHICLE, new LatestPosition(
                VEHICLE, PositionSource.TABLET, NOW.minusSeconds(7200), NOW.minusSeconds(7190),
                new GeoPoint(0.0012, 0.0068), null, null, null)));
        when(positions.findLatestOfShift(VEHICLE, SHIFT, NOW.minusSeconds(121))).thenReturn(Optional.empty());
        when(alerts.insertTabletSilent(any())).thenReturn(true);

        assertThat(detector(120).detect()).isEqualTo(1);

        ArgumentCaptor<NewTabletSilentAlert> created = ArgumentCaptor.forClass(NewTabletSilentAlert.class);
        verify(alerts).insertTabletSilent(created.capture());
        assertThat(created.getValue().silentSince()).isEqualTo(NOW.minusSeconds(121));
        assertThat(created.getValue().position()).isNull();
        assertThat(created.getValue().positionRecordedAt()).isNull();
        verify(positions).findLatestOfShift(VEHICLE, SHIFT, NOW.minusSeconds(121));
        verify(positions, never()).findLatestOnDuty(anyCollection());
    }

    @Test
    void anAlreadyOpenAlertIsNotCountedTwice() {
        openShiftStartedSecondsAgo(3600);
        when(positions.lastReceivedOfShift(any(), any(), any())).thenReturn(Optional.empty());
        when(positions.findLatestOfShift(any(), any(), any())).thenReturn(Optional.empty());
        // Index unique partiel : l'insertion est sans effet quand une alerte non résolue existe déjà.
        when(alerts.insertTabletSilent(any())).thenReturn(false);

        assertThat(detector(120).detect()).isZero();
        // Création sans effet : aucun ALERT_RAISED.
        verifyNoInteractions(messages);
    }
}
