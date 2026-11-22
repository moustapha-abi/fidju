package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Aiguillage de l'écouteur des transitions de course (L1-DSP-02 et L1-DSP-01, partie 4a), sans base : l'attribution
 * est simulée. Une course qui entre en {@code RECHERCHE} lance l'attribution ; une course qui en sort retire sa
 * proposition en attente ; rien d'autre ne fait rien. La décision elle-même (proposition ou bascule) est éprouvée par
 * {@link DispatchAttributionTests}.
 */
class OperatorHandoverTests {

    private static final Instant NOW = Instant.parse("2026-11-01T08:00:00Z");
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a1");

    private final DispatchAttribution attribution = mock(DispatchAttribution.class);
    private final OperatorHandover handover = new OperatorHandover(attribution);

    @Test
    void aRideEnteringTheSearchStartsTheAttribution() {
        handover.on(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE));

        verify(attribution).start(RIDE);
        verify(attribution, never()).withdraw(RIDE);
    }

    /** Livré deux fois, l'événement relance l'attribution ; c'est elle qui n'agit qu'une fois (règle 7). */
    @Test
    void aReplayedEventStartsTheAttributionAgain() {
        handover.on(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE));
        handover.on(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE));

        verify(attribution, times(2)).start(RIDE);
    }

    @ParameterizedTest(name = "de RECHERCHE vers {0}")
    @EnumSource(value = RideStatus.class, names = "RECHERCHE", mode = EnumSource.Mode.EXCLUDE)
    void aRideLeavingTheSearchWithdrawsItsPendingOffer(RideStatus to) {
        handover.on(changed(RideStatus.RECHERCHE, to));

        verify(attribution).withdraw(RIDE);
        verify(attribution, never()).start(RIDE);
    }

    /** Ni l'entrée en recherche ni sa sortie : ignoré. */
    @ParameterizedTest(name = "de DISPATCH_OPERATEUR vers {0}")
    @EnumSource(value = RideStatus.class, names = "RECHERCHE", mode = EnumSource.Mode.EXCLUDE)
    void otherTransitionsAreIgnored(RideStatus to) {
        handover.on(changed(RideStatus.DISPATCH_OPERATEUR, to));

        verifyNoInteractions(attribution);
    }

    @Test
    void theRules() {
        assertThat(OperatorHandover.startsSearch(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE))).isTrue();
        assertThat(OperatorHandover.startsSearch(changed(RideStatus.RECHERCHE, RideStatus.DISPATCH_OPERATEUR)))
                .isFalse();
        assertThat(OperatorHandover.leavesSearch(changed(RideStatus.RECHERCHE, RideStatus.ACCEPTEE))).isTrue();
        assertThat(OperatorHandover.leavesSearch(changed(RideStatus.DEMANDEE, RideStatus.RECHERCHE))).isFalse();
        assertThat(OperatorHandover.leavesSearch(changed(null, RideStatus.DEMANDEE))).isFalse();
    }

    private static RideStatusChanged changed(RideStatus from, RideStatus to) {
        return new RideStatusChanged(RIDE, 2L, 2L, RideOrigin.OPERATEUR, from, to, null, null, null, null, null, NOW);
    }
}
