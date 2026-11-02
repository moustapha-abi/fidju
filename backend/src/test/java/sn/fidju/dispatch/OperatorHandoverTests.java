package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Règle de la bascule en dispatch opérateur (L1-DSP-02), sans base : courses simulées. Tant que l'attribution
 * automatique (L1-DSP-01) n'existe pas, toute course qui entre en {@code RECHERCHE} bascule aussitôt (décision du
 * product owner du 1er novembre 2026), sans lire la disponibilité des chauffeurs.
 */
class OperatorHandoverTests {

    private static final Instant NOW = Instant.parse("2026-11-01T08:00:00Z");
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a1");

    private final List<UUID> handedOver = new ArrayList<>();
    private final OperatorHandover handover = new OperatorHandover(rideId -> handedOver.add(rideId));

    @Test
    void aRideEnteringTheSearchIsHandedOverToTheOperatorAtOnce() {
        handover.on(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE));

        assertThat(handedOver).containsExactly(RIDE);
    }

    /** Livré deux fois, l'événement redemande la bascule ; c'est la transition qui ne se fait qu'une fois (règle 7). */
    @Test
    void aReplayedEventAsksForTheHandOverAgain() {
        handover.on(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE));
        handover.on(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE));

        assertThat(handedOver).containsExactly(RIDE, RIDE);
    }

    /** Seule l'entrée en RECHERCHE déclenche la décision ; les autres transitions sont ignorées. */
    @ParameterizedTest(name = "vers {0}")
    @EnumSource(value = RideStatus.class, names = "RECHERCHE", mode = EnumSource.Mode.EXCLUDE)
    void otherTransitionsAreIgnored(RideStatus to) {
        handover.on(changed(RideStatus.RECHERCHE, to));

        assertThat(handedOver).isEmpty();
    }

    @Test
    void theRules() {
        assertThat(OperatorHandover.startsSearch(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE))).isTrue();
        assertThat(OperatorHandover.startsSearch(changed(RideStatus.RECHERCHE, RideStatus.DISPATCH_OPERATEUR)))
                .isFalse();
        assertThat(OperatorHandover.handsOverAtOnce(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE))).isTrue();
        assertThat(OperatorHandover.handsOverAtOnce(changed(RideStatus.RECHERCHE, RideStatus.DISPATCH_OPERATEUR)))
                .isFalse();
    }

    private static RideStatusChanged changed(RideStatus from, RideStatus to) {
        return new RideStatusChanged(RIDE, 2L, 2L, RideOrigin.OPERATEUR, from, to, null, null, null, null, null, NOW);
    }
}
