package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Refus de désactiver un chauffeur en course ({@link sn.fidju.account.AccountDeactivationGuard}, L1-ACC-02) : le service
 * ouvert est verrouillé avant la lecture des courses actives (SPI {@link DriverRideActivity}, module {@code ride}) ;
 * dépôt et courses simulés.
 */
class DriverAccountDeactivationGuardTests {

    private static final UUID ON_RIDE = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a1");
    private static final UUID IDLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a2");
    private static final UUID OFF_DUTY = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a3");

    private final ShiftRepository shifts = mock(ShiftRepository.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<DriverRideActivity> activities = mock(ObjectProvider.class);
    private final DriverRideActivity activity = mock(DriverRideActivity.class);

    private DriverAccountDeactivationGuard guard() {
        when(activities.orderedStream()).thenAnswer(invocation -> Stream.of(activity));
        when(activity.hasActiveRide(ON_RIDE)).thenReturn(true);
        return new DriverAccountDeactivationGuard(shifts, activities);
    }

    @Test
    void aDriverWithAnActiveRideIsOnARide() {
        when(shifts.findByDriverIdAndStatusForUpdate(ON_RIDE, ShiftStatus.OPEN)).thenReturn(Optional.of(
                ShiftEntity.of(UUID.randomUUID(), ON_RIDE, UUID.randomUUID(), Instant.parse("2026-11-08T06:00:00Z"),
                        100, null)));

        assertThat(guard().hasRideInProgress(ON_RIDE)).isTrue();

        // Verrou du service d'abord, le même que l'attribution manuelle et la course hélée.
        InOrder order = inOrder(shifts, activity);
        order.verify(shifts).findByDriverIdAndStatusForUpdate(ON_RIDE, ShiftStatus.OPEN);
        order.verify(activity).hasActiveRide(ON_RIDE);
    }

    @Test
    void aDriverWithoutActiveRideIsNotOnARide() {
        when(shifts.findByDriverIdAndStatusForUpdate(IDLE, ShiftStatus.OPEN)).thenReturn(Optional.empty());
        when(shifts.findByDriverIdAndStatusForUpdate(OFF_DUTY, ShiftStatus.OPEN)).thenReturn(Optional.empty());

        DriverAccountDeactivationGuard guard = guard();
        assertThat(guard.hasRideInProgress(IDLE)).isFalse();
        assertThat(guard.hasRideInProgress(OFF_DUTY)).isFalse();
    }

    /** Sans implémentation de la SPI des courses : aucun chauffeur n'est en course. */
    @Test
    void withoutRideModuleNoDriverIsOnARide() {
        when(activities.orderedStream()).thenAnswer(invocation -> Stream.empty());

        assertThat(new DriverAccountDeactivationGuard(shifts, activities).hasRideInProgress(ON_RIDE)).isFalse();
    }
}
