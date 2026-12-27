package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.IdGenerator;

/**
 * {@link HeldSafetyAlerts} sans base : quand l'écriture ne met à jour aucune ligne (alerte changée entre-temps), rien
 * n'est publié, fermé, créé ni journalisé comme fait.
 */
@ExtendWith(OutputCaptureExtension.class)
class HeldSafetyAlertsTests {

    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000007a01");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-000000007a02");
    private static final UUID HELD = UUID.fromString("0190d0a0-0000-7000-8000-000000007a03");
    private static final UUID SAFETY = UUID.fromString("0190d0a0-0000-7000-8000-000000007a04");
    private static final Instant NOW = Instant.parse("2026-12-27T10:00:00Z");

    private final HeldSafetyAlertRepository heldAlerts = mock(HeldSafetyAlertRepository.class);
    private final AlertRepository alerts = mock(AlertRepository.class);
    private final AlertMessages messages = mock(AlertMessages.class);
    private final HeldSafetyAlerts service = new HeldSafetyAlerts(heldAlerts, alerts, messages, new IdGenerator());

    /** {@code OPEN} donne la règle {@code Lose}, {@code ACKNOWLEDGED} la règle {@code Replace}. */
    @ParameterizedTest
    @EnumSource(value = AlertStatus.class, names = {"OPEN", "ACKNOWLEDGED"})
    void anOutcomeThatUpdatesNoRowHasNoEffect(AlertStatus status, CapturedOutput output) {
        stored(status);
        when(heldAlerts.recordOutcome(HELD, HeldSafetyAlertOutcome.NO_LONGER_HELD)).thenReturn(false);

        service.apply(new CallingTablet(TABLET, null, null), DRIVER, HELD, HeldSafetyAlertRules.Held.NOTHING, 0, NOW);

        verify(alerts, never()).resolve(any(), any());
        verify(heldAlerts, never()).insert(any());
        verifyNoInteractions(messages);
        assertThat(output.getAll()).doesNotContain(HELD.toString());
    }

    @Test
    void aClosingThatUpdatesNoRowIsNeitherReportedNorLogged(CapturedOutput output) {
        when(heldAlerts.currentAlertsByDriver(TABLET)).thenReturn(Map.of(DRIVER, HELD));
        when(heldAlerts.closeReceived(HELD, SAFETY, NOW)).thenReturn(false);

        assertThat(service.received(TABLET, DRIVER, SAFETY, NOW)).isEmpty();

        verifyNoInteractions(messages);
        assertThat(output.getAll()).doesNotContain(HELD.toString());
    }

    private void stored(AlertStatus status) {
        HeldDriverActionCounts counts = new HeldDriverActionCounts(Map.of(HeldDriverActionType.SAFETY_ALERT, 1));
        when(alerts.find(HELD)).thenReturn(Optional.of(new AlertRepository.StoredAlert(
                HELD, AlertType.HELD_SAFETY_ALERT, status, null, DRIVER, null, null, null, null, NOW, null, null,
                null, null, null, null, null,
                new AlertRepository.HeldDetail(TABLET, counts, NOW, null))));
    }
}
