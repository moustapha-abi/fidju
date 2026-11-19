package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.AlertRepository.NewOutOfZoneAlert;
import sn.fidju.tracking.PositionRepository.NewPosition;
import sn.fidju.tracking.ZoneRepository.ServiceAreaCheck;

/**
 * Règle de l'alerte « sortie de zone » ({@link OutOfZoneAlerts}), dépôts simulés, sans base. La zone simulée est le
 * demi-plan de latitude inférieure à {@value #BORDER} ; les coordonnées sont fictives.
 */
class OutOfZoneAlertsTests {

    private static final double BORDER = 1.0;
    private static final double INSIDE = 0.5;
    private static final double OUTSIDE = 2.5;

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000f101");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000f201");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-00000000f301");
    private static final Instant T0 = Instant.parse("2026-11-19T08:00:00Z");
    private static final Instant NOW = Instant.parse("2026-11-19T09:00:00Z");

    private final ZoneRepository zones = mock(ZoneRepository.class);
    private final PositionRepository positions = mock(PositionRepository.class);
    private final AlertRepository alerts = mock(AlertRepository.class);
    private final AlertMessages messages = mock(AlertMessages.class);
    private final ShiftPeriod shift = new ShiftPeriod(SHIFT, DRIVER, VEHICLE, T0, null);

    /** Positions déjà enregistrées du service, lues par la requête du point précédent. */
    private final List<NewPosition> stored = new ArrayList<>();

    private OutOfZoneAlerts detection;

    @BeforeEach
    void wire() {
        when(zones.checkServiceArea(any())).thenAnswer(call -> {
            GeoPoint point = call.getArgument(0);
            return new ServiceAreaCheck(1, point.lat() < BORDER);
        });
        when(positions.findPointBefore(eq(VEHICLE), eq(SHIFT), eq(T0), any())).thenAnswer(call -> {
            Instant before = call.getArgument(3);
            return stored.stream()
                    .filter(position -> position.recordedAt().isBefore(before))
                    .max(Comparator.comparing(NewPosition::recordedAt))
                    .map(position -> new GeoPoint(position.lat(), position.lng()));
        });
        when(positions.findPointAfter(eq(VEHICLE), eq(SHIFT), eq(T0), any())).thenAnswer(call -> {
            Instant after = call.getArgument(3);
            return stored.stream()
                    .filter(position -> position.recordedAt().isAfter(after))
                    .min(Comparator.comparing(NewPosition::recordedAt))
                    .map(position -> new PositionRepository.MeasuredPoint(
                            new GeoPoint(position.lat(), position.lng()), position.recordedAt()));
        });
        when(alerts.insertOutOfZone(any(), anyBoolean())).thenReturn(true);
        detection = new OutOfZoneAlerts(
                zones, positions, alerts, messages, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void leavingTheZoneAfterAPointInsideRaisesAnAlertWithTheMeasuredTime() {
        int created = detect(point(0, INSIDE), point(60, OUTSIDE));

        assertThat(created).isEqualTo(1);
        NewOutOfZoneAlert alert = onlyAlert();
        assertThat(alert.vehicleId()).isEqualTo(VEHICLE);
        assertThat(alert.driverId()).isEqualTo(DRIVER);
        assertThat(alert.shiftId()).isEqualTo(SHIFT);
        assertThat(alert.positionRecordedAt()).isEqualTo(T0.plusSeconds(60));
        assertThat(alert.position()).isEqualTo(new GeoPoint(OUTSIDE, 0));
        assertThat(alert.createdAt()).isEqualTo(NOW);
        verify(messages).raised(alert.id());
    }

    @Test
    void successivePointsOutsideRaiseASingleAlert() {
        int created = detect(point(0, INSIDE), point(60, OUTSIDE), point(120, OUTSIDE + 0.1), point(180, OUTSIDE));

        assertThat(created).isEqualTo(1);
        assertThat(onlyAlert().positionRecordedAt()).isEqualTo(T0.plusSeconds(60));
    }

    @Test
    void aFollowingBatchWhileStillOutsideRaisesNothing() {
        stored.add(position(0, INSIDE));
        stored.add(position(60, OUTSIDE));
        detect(point(120, OUTSIDE), point(180, OUTSIDE));

        verify(alerts, never()).insertOutOfZone(any(), anyBoolean());
        verifyNoInteractions(messages);
    }

    /** Le dépôt accepte l'insertion (alerte précédente accusée) : la nouvelle sortie ouvre une nouvelle alerte. */
    @Test
    void returningInsideThenLeavingAgainAfterTheAcknowledgementRaisesASecondAlert() {
        stored.add(position(0, INSIDE));
        stored.add(position(60, OUTSIDE));

        int created = detect(point(120, INSIDE), point(180, OUTSIDE));

        assertThat(created).isEqualTo(1);
        assertThat(onlyAlert().positionRecordedAt()).isEqualTo(T0.plusSeconds(180));
    }

    /**
     * Deux sorties dans le même lot : la détection tente les deux insertions et c'est le dépôt (index unique partiel,
     * V33) qui refuse la seconde, l'alerte du service étant ouverte ; une seule alerte est annoncée.
     */
    @Test
    void returnAndSecondExitInTheSameBatchWhileTheFirstAlertIsOpenRaiseASingleAlert() {
        when(alerts.insertOutOfZone(any(), anyBoolean())).thenReturn(true, false);

        int created = detect(point(0, INSIDE), point(60, OUTSIDE), point(120, INSIDE), point(180, OUTSIDE));

        assertThat(created).isEqualTo(1);
        ArgumentCaptor<NewOutOfZoneAlert> captor = ArgumentCaptor.forClass(NewOutOfZoneAlert.class);
        verify(alerts, times(2)).insertOutOfZone(captor.capture(), anyBoolean());
        assertThat(captor.getAllValues())
                .extracting(NewOutOfZoneAlert::positionRecordedAt)
                .containsExactly(T0.plusSeconds(60), T0.plusSeconds(180));
        verify(messages, times(1)).raised(captor.getAllValues().get(0).id());
        verify(messages, never()).raised(captor.getAllValues().get(1).id());
    }

    /** Une fois la première alerte accusée, le dépôt accepte la seconde : deux alertes, deux annonces. */
    @Test
    void returnAndSecondExitInTheSameBatchAfterTheAcknowledgementRaiseTwoAlerts() {
        int created = detect(point(0, INSIDE), point(60, OUTSIDE), point(120, INSIDE), point(180, OUTSIDE));

        assertThat(created).isEqualTo(2);
        ArgumentCaptor<NewOutOfZoneAlert> captor = ArgumentCaptor.forClass(NewOutOfZoneAlert.class);
        verify(alerts, times(2)).insertOutOfZone(captor.capture(), anyBoolean());
        verify(messages, times(2)).raised(any());
    }

    /** Alerte du service encore ouverte (insertion refusée) : rien n'est annoncé, quel que soit le lot. */
    @Test
    void anExitRefusedByTheRepositoryAnnouncesNothing() {
        when(alerts.insertOutOfZone(any(), anyBoolean())).thenReturn(false);
        stored.add(position(0, INSIDE));

        int created = detect(point(60, OUTSIDE));

        assertThat(created).isZero();
        verify(alerts).insertOutOfZone(any(), anyBoolean());
        verifyNoInteractions(messages);
    }

    @Test
    void anUnorderedBatchRaisesTheAlertAtTheFirstPointOutsideInMeasuredOrder() {
        int created = detect(point(180, OUTSIDE), point(60, OUTSIDE), point(0, INSIDE), point(120, OUTSIDE));

        assertThat(created).isEqualTo(1);
        assertThat(onlyAlert().positionRecordedAt()).isEqualTo(T0.plusSeconds(60));
    }

    @Test
    void aFirstPointOutsideWithoutAnyPreviousPointOfTheShiftIsAnExit() {
        assertThat(detect(point(0, OUTSIDE))).isEqualTo(1);
        assertThat(onlyAlert().positionRecordedAt()).isEqualTo(T0);
    }

    /** Lot 1 hors zone à 08:01 et 08:03 ; lot 2 tardif dans la zone à 08:02 : le point de 08:03 devient une sortie. */
    @Test
    void aLateInsidePointMakesTheStoredFollowingPointOutsideAnExit() {
        assertThat(detect(point(60, OUTSIDE), point(180, OUTSIDE))).isEqualTo(1);

        assertThat(detect(point(120, INSIDE))).isEqualTo(1);

        ArgumentCaptor<NewOutOfZoneAlert> captor = ArgumentCaptor.forClass(NewOutOfZoneAlert.class);
        verify(alerts, times(2)).insertOutOfZone(captor.capture(), anyBoolean());
        assertThat(captor.getAllValues())
                .extracting(NewOutOfZoneAlert::positionRecordedAt)
                .containsExactly(T0.plusSeconds(60), T0.plusSeconds(180));
        assertThat(captor.getAllValues().get(1).position()).isEqualTo(new GeoPoint(OUTSIDE, 0));
        verify(messages, times(2)).raised(any());
    }

    @Test
    void aLateInsidePointFollowedByAStoredPointInsideRaisesNothing() {
        detect(point(60, INSIDE), point(180, INSIDE));

        assertThat(detect(point(120, INSIDE))).isZero();
        verify(alerts, never()).insertOutOfZone(any(), anyBoolean());
    }

    @Test
    void aReplayedBatchRaisesNoSecondAlert() {
        when(alerts.insertOutOfZone(any(), anyBoolean())).thenReturn(true, false);
        stored.add(position(0, INSIDE));
        stored.add(position(60, OUTSIDE));

        assertThat(detect(point(0, INSIDE), point(60, OUTSIDE))).isEqualTo(1);
        assertThat(detect(point(0, INSIDE), point(60, OUTSIDE))).isZero();

        // Le dépôt refuse le doublon (même service, même heure de sortie) : un seul message.
        verify(messages, times(1)).raised(any());
    }

    @Test
    void pointsInsideTheZoneRaiseNothing() {
        assertThat(detect(point(0, INSIDE), point(60, INSIDE))).isZero();
        verify(alerts, never()).insertOutOfZone(any(), anyBoolean());
    }

    @Test
    void withoutAnyServiceZoneNothingIsRaised() {
        // doReturn : « when(...) » rappellerait la réponse de wire() avec un point nul.
        doReturn(new ServiceAreaCheck(0, false)).when(zones).checkServiceArea(any());

        assertThat(detect(point(0, OUTSIDE), point(60, OUTSIDE))).isZero();
        verify(alerts, never()).insertOutOfZone(any(), anyBoolean());
        verifyNoInteractions(messages);
    }

    @Test
    void offDutyPointsAreNeverExamined() {
        NewPosition offDuty = new NewPosition(
                VEHICLE, PositionSource.TABLET, T0, NOW, OUTSIDE, 0, null, null, null, null);

        assertThat(detection.detectOnPositions(shift, List.of(offDuty))).isZero();
        verifyNoInteractions(alerts, zones, positions, messages);
    }

    /** Service clos : la décision « une seule alerte au total » est demandée au dépôt (drapeau {@code true}). */
    @Test
    void aClosedShiftAsksTheRepositoryForAtMostOneAlertInTotal() {
        ShiftPeriod closed = new ShiftPeriod(SHIFT, DRIVER, VEHICLE, T0, T0.plusSeconds(600));
        when(alerts.insertOutOfZone(any(), anyBoolean())).thenReturn(true, false);

        int created = detection.detectOnPositions(
                closed, List.of(point(0, INSIDE), point(60, OUTSIDE), point(120, INSIDE), point(180, OUTSIDE)));

        assertThat(created).isEqualTo(1);
        verify(alerts, times(2)).insertOutOfZone(any(), eq(true));
        verify(alerts, never()).insertOutOfZone(any(), eq(false));
        verify(messages, times(1)).raised(any());
    }

    /** Service ouvert : le drapeau est {@code false}, la règle est l'index des alertes ouvertes. */
    @Test
    void anOpenShiftDoesNotAskForTheClosedShiftRule() {
        detect(point(0, INSIDE), point(60, OUTSIDE));

        verify(alerts).insertOutOfZone(any(), eq(false));
    }

    @Test
    void theVehicleLockIsTakenBeforeAnyAlertIsRead() {
        detect(point(0, INSIDE));
        verify(alerts).lockOutOfZone(VEHICLE);
    }

    @Test
    void exitRuleTruthTable() {
        assertThat(OutOfZoneAlerts.isExit(true, Optional.of(true))).isFalse();
        assertThat(OutOfZoneAlerts.isExit(true, Optional.of(false))).isFalse();
        assertThat(OutOfZoneAlerts.isExit(true, Optional.empty())).isFalse();
        assertThat(OutOfZoneAlerts.isExit(false, Optional.of(true))).isTrue();
        assertThat(OutOfZoneAlerts.isExit(false, Optional.of(false))).isFalse();
        assertThat(OutOfZoneAlerts.isExit(false, Optional.empty())).isTrue();
    }

    @Test
    void theNewAlertNeverShowsItsCoordinates() {
        NewOutOfZoneAlert alert = new NewOutOfZoneAlert(
                UUID.randomUUID(), VEHICLE, DRIVER, SHIFT, new GeoPoint(12.5671234, -16.2781234), T0, NOW);

        assertThat(alert.toString()).doesNotContain("5671234", "2781234").contains(VEHICLE.toString());
    }

    /** Enregistre les points dans la « base » puis les examine, comme la transaction d'enregistrement du lot. */
    private int detect(NewPosition... batch) {
        stored.addAll(List.of(batch));
        return detection.detectOnPositions(shift, List.of(batch));
    }

    private NewOutOfZoneAlert onlyAlert() {
        ArgumentCaptor<NewOutOfZoneAlert> captor = ArgumentCaptor.forClass(NewOutOfZoneAlert.class);
        verify(alerts).insertOutOfZone(captor.capture(), anyBoolean());
        return captor.getValue();
    }

    private static NewPosition point(long secondsAfterStart, double lat) {
        return position(secondsAfterStart, lat);
    }

    private static NewPosition position(long secondsAfterStart, double lat) {
        return new NewPosition(
                VEHICLE, PositionSource.TABLET, T0.plusSeconds(secondsAfterStart), NOW, lat, 0, null, null, null,
                SHIFT);
    }
}
