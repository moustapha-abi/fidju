package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.fleet.MaintenanceDueChanged;
import sn.fidju.fleet.MaintenanceDueStatus;
import sn.fidju.tracking.AlertRepository.MaintenanceDue;
import sn.fidju.tracking.AlertRepository.NewMaintenanceDueAlert;
import sn.fidju.tracking.MaintenanceDueAlerts.Action;

/**
 * Décision de l'alerte « entretien dû » ({@link MaintenanceDueAlerts#decide}, L1-FLT-02, partie 6a), sans base : ouverte
 * à l'entrée dans le préavis ou à l'échéance, fermée à la sortie, remplacée quand l'échéance du plan ou son cycle
 * (dernier entretien réalisé) change.
 */
class MaintenanceDueAlertsRulesTests {

    private static final UUID PLAN = UUID.fromString("0190d0a0-0000-7000-8000-00000000e701");
    private static final UUID RECORD_1 = UUID.fromString("0190d0a0-0000-7000-8000-00000000e711");
    private static final UUID RECORD_2 = UUID.fromString("0190d0a0-0000-7000-8000-00000000e712");
    private static final MaintenanceDue DUE_5000 = new MaintenanceDue(PLAN, 5_000L, null, null);

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MaintenanceDueStatus.class, names = {"DUE_SOON", "OVERDUE"})
    void aDueStatusWithoutAlertOpensOne(MaintenanceDueStatus status) {
        assertThat(MaintenanceDueAlerts.decide(status, DUE_5000, null)).isEqualTo(Action.OPEN);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MaintenanceDueStatus.class, names = {"UPCOMING", "COMPLETED", "INACTIVE"})
    void aStatusOutOfTheNoticeWithoutAlertDoesNothing(MaintenanceDueStatus status) {
        assertThat(MaintenanceDueAlerts.decide(status, DUE_5000, null)).isEqualTo(Action.NONE);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MaintenanceDueStatus.class, names = {"DUE_SOON", "OVERDUE"})
    void theSameDueStillDueKeepsTheAlert(MaintenanceDueStatus status) {
        assertThat(MaintenanceDueAlerts.decide(status, DUE_5000, new MaintenanceDue(PLAN, 5_000L, null, null)))
                .isEqualTo(Action.NONE);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MaintenanceDueStatus.class, names = {"UPCOMING", "COMPLETED", "INACTIVE"})
    void leavingTheNoticeResolvesTheAlert(MaintenanceDueStatus status) {
        assertThat(MaintenanceDueAlerts.decide(status, DUE_5000, DUE_5000)).isEqualTo(Action.RESOLVE);
        // Même si l'échéance a changé entre-temps (entretien réalisé, plan modifié).
        assertThat(MaintenanceDueAlerts.decide(status, new MaintenanceDue(PLAN, 9_800L, null, RECORD_1), DUE_5000))
                .isEqualTo(Action.RESOLVE);
    }

    @Test
    void aNewDueStillInItsNoticeReplacesTheAlert() {
        MaintenanceDue next = new MaintenanceDue(PLAN, 5_100L, null, RECORD_1);
        assertThat(MaintenanceDueAlerts.decide(MaintenanceDueStatus.DUE_SOON, next, DUE_5000))
                .isEqualTo(Action.REPLACE);
        MaintenanceDue withDate = new MaintenanceDue(PLAN, 5_000L, LocalDate.parse("2026-12-01"), null);
        assertThat(MaintenanceDueAlerts.decide(MaintenanceDueStatus.OVERDUE, withDate, DUE_5000))
                .isEqualTo(Action.REPLACE);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MaintenanceDueStatus.class, names = {"DUE_SOON", "OVERDUE"})
    void theSameDueOfANewCycleReplacesTheAlert(MaintenanceDueStatus status) {
        // Plan à 5 000 km, préavis 500 km, périodicité 500 km, entretenu à 4 500 km : échéance suivante 5 000 km.
        assertThat(MaintenanceDueAlerts.decide(status, new MaintenanceDue(PLAN, 5_000L, null, RECORD_1), DUE_5000))
                .as("premier entretien réalisé")
                .isEqualTo(Action.REPLACE);
        assertThat(MaintenanceDueAlerts.decide(
                        status,
                        new MaintenanceDue(PLAN, 5_000L, null, RECORD_2),
                        new MaintenanceDue(PLAN, 5_000L, null, RECORD_1)))
                .as("entretien suivant réalisé")
                .isEqualTo(Action.REPLACE);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MaintenanceDueStatus.class, names = {"DUE_SOON", "OVERDUE"})
    void theSameDueOfTheSameCycleKeepsTheAlert(MaintenanceDueStatus status) {
        assertThat(MaintenanceDueAlerts.decide(
                        status,
                        new MaintenanceDue(PLAN, 5_000L, null, RECORD_1),
                        new MaintenanceDue(PLAN, 5_000L, null, RECORD_1)))
                .isEqualTo(Action.NONE);
    }

    @Test
    void isDueMatchesTheContract() {
        assertThat(MaintenanceDueStatus.DUE_SOON.isDue()).isTrue();
        assertThat(MaintenanceDueStatus.OVERDUE.isDue()).isTrue();
        assertThat(MaintenanceDueStatus.UPCOMING.isDue()).isFalse();
        assertThat(MaintenanceDueStatus.COMPLETED.isDue()).isFalse();
        assertThat(MaintenanceDueStatus.INACTIVE.isDue()).isFalse();
    }

    @Test
    void anAlertCarriesAtLeastOneDue() {
        Instant now = Instant.parse("2026-11-06T10:00:00Z");
        assertThatThrownBy(() -> new NewMaintenanceDueAlert(
                        UUID.randomUUID(), UUID.randomUUID(), new MaintenanceDue(PLAN, null, null, null), now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MaintenanceDue(null, 5_000L, null, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void theEventCarriesIdentifiersStatusAndTimeOnly() {
        UUID vehicle = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-06T10:00:00Z");
        MaintenanceDueChanged event = new MaintenanceDueChanged(PLAN, vehicle, MaintenanceDueStatus.DUE_SOON, now);
        assertThat(event.maintenancePlanId()).isEqualTo(PLAN);
        assertThatThrownBy(() -> new MaintenanceDueChanged(PLAN, vehicle, null, now))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new MaintenanceDueChanged(null, vehicle, MaintenanceDueStatus.UPCOMING, now))
                .isInstanceOf(NullPointerException.class);
    }
}
