package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;
import sn.fidju.tracking.HeldSafetyAlertRules.Current;
import sn.fidju.tracking.HeldSafetyAlertRules.Held;

/** Cycle et visibilité de l'alerte {@code HELD_SAFETY_ALERT} (ADR 0093), sans base. */
class HeldSafetyAlertRulesTests {

    private static final Instant AT = Instant.parse("2026-12-27T10:00:00Z");
    private static final Held ONE = new Held(1, AT);

    @Test
    void aHeldSafetyAlertOpensOnlyWithoutACurrentOne() {
        assertThat(HeldSafetyAlertRules.apply(null, ONE, 0)).isEqualTo(new HeldSafetyAlertRules.Open(ONE));
        // Supprimée avant d'avoir été signalée : aucun signalement ne l'a comptée gardée.
        assertThat(HeldSafetyAlertRules.apply(null, Held.NOTHING, 1)).isEqualTo(new HeldSafetyAlertRules.Unchanged());
    }

    @Test
    void theCurrentAlertFollowsTheCountAndTheTime() {
        Current current = new Current(AlertStatus.ACKNOWLEDGED, ONE);
        assertThat(HeldSafetyAlertRules.apply(current, ONE, 0)).isEqualTo(new HeldSafetyAlertRules.Unchanged());
        for (Held changed : new Held[] {new Held(2, AT), new Held(1, AT.plusSeconds(1)), new Held(1, null)}) {
            assertThat(HeldSafetyAlertRules.apply(current, changed, 0))
                    .isEqualTo(new HeldSafetyAlertRules.Update(changed));
        }
    }

    @Test
    void anOpenAlertNoLongerHeldWaitsForTheAcknowledgement() {
        Current open = new Current(AlertStatus.OPEN, ONE);
        assertThat(HeldSafetyAlertRules.apply(open, Held.NOTHING, 0))
                .isEqualTo(new HeldSafetyAlertRules.Lose(HeldSafetyAlertOutcome.NO_LONGER_HELD));
        assertThat(HeldSafetyAlertRules.apply(open, Held.NOTHING, 1))
                .isEqualTo(new HeldSafetyAlertRules.Lose(HeldSafetyAlertOutcome.EXPIRED_ON_PHONE));
    }

    @Test
    void anAcknowledgedAlertLostIsReplaced() {
        Current acknowledged = new Current(AlertStatus.ACKNOWLEDGED, ONE);
        assertThat(HeldSafetyAlertRules.apply(acknowledged, Held.NOTHING, 0))
                .isEqualTo(new HeldSafetyAlertRules.Replace(HeldSafetyAlertOutcome.NO_LONGER_HELD));
        assertThat(HeldSafetyAlertRules.apply(acknowledged, Held.NOTHING, 2))
                .isEqualTo(new HeldSafetyAlertRules.Replace(HeldSafetyAlertOutcome.EXPIRED_ON_PHONE));
    }

    /** Question 107, option A : toujours la visibilité de {@code SAFETY}, pour chaque rôle. */
    @ParameterizedTest
    @EnumSource(Role.class)
    void theVisibilityIsTheOneOfSafety(Role role) {
        Set<Role> roles = Set.of(role);
        assertThat(AlertVisibility.isVisible(AlertType.HELD_SAFETY_ALERT, roles))
                .isEqualTo(AlertVisibility.isVisible(AlertType.SAFETY, roles));
        assertThat(AlertVisibility.acknowledgerRole(AlertType.HELD_SAFETY_ALERT, roles))
                .isEqualTo(AlertVisibility.acknowledgerRole(AlertType.SAFETY, roles));
    }

    @Test
    void everyAlertTypeHasAnAcknowledger() {
        assertThat(Arrays.stream(AlertType.values())
                        .map(type -> AlertVisibility.acknowledgerRole(type, Set.of(Role.values()))))
                .allMatch(java.util.Optional::isPresent);
    }
}
