package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.tracking.HeldDriverActionsRules.Current;
import sn.fidju.tracking.HeldDriverActionsRules.Held;
import sn.fidju.tracking.HeldDriverActionsRules.Open;
import sn.fidju.tracking.HeldDriverActionsRules.Replace;
import sn.fidju.tracking.HeldDriverActionsRules.Unchanged;
import sn.fidju.tracking.HeldDriverActionsRules.Update;

/** Cycle de l'alerte {@code HELD_DRIVER_ACTIONS} (question 101, option B), sans base. */
class HeldDriverActionsRulesTests {

    private static final Instant SINCE = Instant.parse("2026-12-27T08:00:00Z");
    private static final HeldDriverActionCounts NONE = HeldDriverActionCounts.NONE;
    private static final HeldDriverActionCounts ONE =
            new HeldDriverActionCounts(Map.of(HeldDriverActionType.CASH_PAYMENT, 1));
    private static final HeldDriverActionCounts TWO =
            new HeldDriverActionCounts(Map.of(HeldDriverActionType.CASH_PAYMENT, 2));
    private static final Held HELD = new Held(ONE, SINCE);

    @Test
    void anAlertOpensOnlyWithHeldActionsOrANewDeletion() {
        assertThat(apply(null, Held.NOTHING, NONE)).isEqualTo(new Unchanged());
        assertThat(apply(null, HELD, NONE)).isEqualTo(new Open(HELD, NONE));
        assertThat(apply(null, Held.NOTHING, ONE)).isEqualTo(new Open(Held.NOTHING, ONE));
        // Signalement ancien : ses actions gardées ne comptent pas, ses suppressions si.
        assertThat(apply(null, null, NONE)).isEqualTo(new Unchanged());
        assertThat(apply(null, null, ONE)).isEqualTo(new Open(Held.NOTHING, ONE));
    }

    @ParameterizedTest
    @EnumSource(value = AlertStatus.class, names = {"OPEN", "ACKNOWLEDGED"})
    void withoutDeletionTheAlertClosesAsSoonAsNothingIsHeld(AlertStatus status) {
        assertThat(apply(new Current(status, HELD, NONE), Held.NOTHING, NONE))
                .isEqualTo(new Update(Held.NOTHING, NONE, true));
    }

    @Test
    void withADeletionAnOpenAlertWaitsForTheAcknowledgement() {
        assertThat(apply(new Current(AlertStatus.OPEN, HELD, ONE), Held.NOTHING, NONE))
                .isEqualTo(new Update(Held.NOTHING, ONE, false));
        assertThat(apply(new Current(AlertStatus.OPEN, HELD, NONE), Held.NOTHING, ONE))
                .isEqualTo(new Update(Held.NOTHING, ONE, false));
        assertThat(apply(new Current(AlertStatus.OPEN, Held.NOTHING, ONE), Held.NOTHING, NONE))
                .isEqualTo(new Unchanged());
        assertThat(apply(new Current(AlertStatus.OPEN, HELD, ONE), HELD, ONE)).isEqualTo(new Update(HELD, TWO, false));
    }

    @Test
    void anAcknowledgedAlertWithADeletionClosesWhenNothingIsHeld() {
        assertThat(apply(new Current(AlertStatus.ACKNOWLEDGED, HELD, ONE), Held.NOTHING, NONE))
                .isEqualTo(new Update(Held.NOTHING, ONE, true));
    }

    @Test
    void aNewDeletionReplacesAnAcknowledgedAlert() {
        Current acknowledged = new Current(AlertStatus.ACKNOWLEDGED, HELD, TWO);
        // La nouvelle alerte ne porte que les seules suppressions nouvelles.
        assertThat(apply(acknowledged, Held.NOTHING, ONE)).isEqualTo(new Replace(Held.NOTHING, ONE));
        assertThat(apply(acknowledged, null, ONE)).isEqualTo(new Replace(HELD, ONE));
    }

    @Test
    void anOlderReportNeitherChangesNorClosesWhatIsHeld() {
        assertThat(apply(new Current(AlertStatus.ACKNOWLEDGED, HELD, NONE), null, NONE)).isEqualTo(new Unchanged());
        assertThat(apply(new Current(AlertStatus.OPEN, HELD, NONE), null, ONE))
                .isEqualTo(new Update(HELD, ONE, false));
    }

    private static HeldDriverActionsRules.Change apply(Current current, Held reported, HeldDriverActionCounts expired) {
        return HeldDriverActionsRules.apply(current, reported, expired);
    }
}
