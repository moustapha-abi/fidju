package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sn.fidju.shared.GeoPoint;
import sn.fidju.tracking.PositionQueries.ShiftOnVehicle;
import sn.fidju.tracking.PositionQueries.VehiclePosition;

/**
 * Filtre d'ancienneté de {@link PositionQueries#findOnDutyWithin} (décision du 21 novembre 2026, option B), sans base :
 * l'instant limite transmis au dépôt vient du délai « tablette silencieuse » et de l'horloge du cœur ; sans délai fixé,
 * aucun filtre. Le filtre lui-même (SQL) est éprouvé par {@code PositionQueriesSilentThresholdIntegrationTests}.
 */
class PositionQueriesImplTests {

    private static final Instant NOW = Instant.parse("2026-11-21T10:00:00.123Z");
    private static final GeoPoint CENTER = new GeoPoint(12.56, -16.27);
    private static final List<ShiftOnVehicle> SHIFTS =
            List.of(new ShiftOnVehicle(UUID.randomUUID(), UUID.randomUUID(), NOW.minusSeconds(3600)));

    private final PositionRepository repository = mock(PositionRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private final TrackingSettingsStore settings = mock(TrackingSettingsStore.class);

    private PositionQueriesImpl queries(Integer thresholdSeconds) {
        when(settings.silentTabletThreshold())
                .thenReturn(Optional.ofNullable(thresholdSeconds).map(Duration::ofSeconds));
        return new PositionQueriesImpl(repository, settings, clock);
    }

    @Test
    void withAThresholdTheRepositoryIsAskedForPositionsReceivedWithinThatDelayOfNow() {
        VehiclePosition kept = new VehiclePosition(SHIFTS.get(0).vehicleId(), CENTER, NOW.minusSeconds(30));
        when(repository.findLatestOnDutyWithin(anyCollection(), any(GeoPoint.class), anyInt(), any(Instant.class)))
                .thenReturn(List.of(kept));

        List<VehiclePosition> found = queries(120).findOnDutyWithin(SHIFTS, CENTER, 1500);

        assertThat(found).containsExactly(kept);
        verify(repository).findLatestOnDutyWithin(
                eq(SHIFTS), eq(CENTER), eq(1500), eq(Instant.parse("2026-11-21T09:58:00.123Z")));
    }

    @Test
    void withoutAThresholdNoAgeFilterIsApplied() {
        when(repository.findLatestOnDutyWithin(anyCollection(), any(GeoPoint.class), anyInt(), isNull()))
                .thenReturn(List.of());

        queries(null).findOnDutyWithin(SHIFTS, CENTER, 1500);

        verify(repository).findLatestOnDutyWithin(eq(SHIFTS), eq(CENTER), eq(1500), isNull());
    }

    @Test
    void theLimitInstantIsTheOneBeyondWhichTheSilentTabletRuleFlagsTheTablet() {
        Duration threshold = Duration.ofSeconds(120);
        Instant limit = PositionQueriesImpl.receivedNotBefore(NOW, threshold);

        // Reçue exactement à la limite : pas silencieuse, donc retenue (>= limite) ; une milliseconde avant : écartée.
        assertThat(SilentTabletAlerts.isSilent(NOW, threshold, limit)).isFalse();
        assertThat(SilentTabletAlerts.isSilent(NOW, threshold, limit.minusMillis(1))).isTrue();
    }
}
