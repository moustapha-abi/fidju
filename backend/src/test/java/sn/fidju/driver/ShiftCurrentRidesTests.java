package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Course en cours d'un service ({@code Shift.currentRideId}, contrat 3.23.0, L1-RID-04) : lue par la SPI
 * {@link DriverRideActivity}, jamais pour un service fermé ; SPI simulée.
 */
class ShiftCurrentRidesTests {

    private static final Instant START = Instant.parse("2026-12-10T06:00:00Z");
    private static final Instant END = Instant.parse("2026-12-10T18:00:00Z");

    private static final UUID DRIVER_A = UUID.fromString("0190d0a0-0000-7000-8000-0000000c1001");
    private static final UUID DRIVER_B = UUID.fromString("0190d0a0-0000-7000-8000-0000000c1002");
    private static final UUID DRIVER_C = UUID.fromString("0190d0a0-0000-7000-8000-0000000c1003");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000c2001");
    private static final UUID RIDE_A = UUID.fromString("0190d0a0-0000-7000-8000-0000000c3001");
    private static final UUID RIDE_B = UUID.fromString("0190d0a0-0000-7000-8000-0000000c3002");

    private final DriverRideActivity activity = mock(DriverRideActivity.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<DriverRideActivity> activities = mock(ObjectProvider.class);

    private ShiftCurrentRides currentRides;

    @BeforeEach
    void setUp() {
        when(activities.orderedStream()).thenAnswer(invocation -> Stream.of(activity));
        when(activity.activeRides(any())).thenAnswer(invocation -> {
            Collection<UUID> asked = invocation.getArgument(0);
            Map<UUID, UUID> all = Map.of(DRIVER_A, RIDE_A, DRIVER_B, RIDE_B);
            return all.entrySet().stream()
                    .filter(entry -> asked.contains(entry.getKey()))
                    .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        });
        currentRides = new ShiftCurrentRides(activities);
    }

    @Test
    void anOpenShiftGivesTheActiveRideOfItsDriver() {
        ShiftEntity shift = open(DRIVER_A);

        assertThat(currentRides.of(shift)).isEqualTo(RIDE_A);
    }

    @Test
    void anOpenShiftWithoutActiveRideGivesNull() {
        assertThat(currentRides.of(open(DRIVER_C))).isNull();
    }

    @Test
    void aClosedShiftGivesNullEvenIfItsDriverHasARideAndDoesNotReadTheRides() {
        ShiftEntity closed = closed(DRIVER_A);

        assertThat(currentRides.of(closed)).isNull();
        verify(activity, never()).activeRides(any());
    }

    @Test
    void aListMixesOpenAndClosedShiftsWithASingleRead() {
        ShiftEntity openA = open(DRIVER_A);
        ShiftEntity closedB = closed(DRIVER_B);
        ShiftEntity openC = open(DRIVER_C);

        Map<UUID, UUID> rides = currentRides.ofShifts(List.of(openA, closedB, openC));

        assertThat(rides).containsOnlyKeys(openA.getId()).containsEntry(openA.getId(), RIDE_A);
        verify(activity).activeRides(java.util.Set.of(DRIVER_A, DRIVER_C));
    }

    @Test
    void anotherDriversRideIsNeverAttached() {
        ShiftEntity openC = open(DRIVER_C);

        assertThat(currentRides.ofShifts(List.of(openC))).isEmpty();
    }

    @Test
    void anEmptyListReadsNothing() {
        assertThat(currentRides.ofShifts(List.of())).isEmpty();
        verify(activity, never()).activeRides(any());
    }

    private static ShiftEntity open(UUID driver) {
        return ShiftEntity.of(UUID.randomUUID(), driver, VEHICLE, START, 1_000L, null);
    }

    private static ShiftEntity closed(UUID driver) {
        ShiftEntity shift = open(driver);
        shift.close(END, 1_010L, null);
        return shift;
    }
}
