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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;

/**
 * Disponibilité des chauffeurs ({@link DriverAvailability}, L1-DSP-02) : service ouvert, véhicule {@code ACTIVE}, aucune
 * course active ; dépôt, flotte et courses simulés.
 */
class DriverAvailabilityQueriesTests {

    private static final Instant START = Instant.parse("2026-11-01T06:00:00Z");

    private static final UUID FREE = UUID.fromString("0190d0a0-0000-7000-8000-0000000008d1");
    private static final UUID BUSY = UUID.fromString("0190d0a0-0000-7000-8000-0000000008d2");
    private static final UUID IN_MAINTENANCE = UUID.fromString("0190d0a0-0000-7000-8000-0000000008d3");
    private static final UUID V_FREE = UUID.fromString("0190d0a0-0000-7000-8000-0000000008e1");
    private static final UUID V_BUSY = UUID.fromString("0190d0a0-0000-7000-8000-0000000008e2");
    private static final UUID V_MAINTENANCE = UUID.fromString("0190d0a0-0000-7000-8000-0000000008e3");

    private static final UUID BUSY_RIDE = UUID.fromString("0190d0a0-0000-7000-8000-0000000008f2");

    private final ShiftRepository shifts = mock(ShiftRepository.class);
    private final FleetService fleet = mock(FleetService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<DriverRideActivity> activities = mock(ObjectProvider.class);
    private final Set<UUID> onRide = Set.of(BUSY);

    private final ShiftEntity freeShift = ShiftEntity.of(UUID.randomUUID(), FREE, V_FREE, START, 100, null);
    private final ShiftEntity busyShift = ShiftEntity.of(UUID.randomUUID(), BUSY, V_BUSY, START, 100, null);
    private final ShiftEntity maintenanceShift =
            ShiftEntity.of(UUID.randomUUID(), IN_MAINTENANCE, V_MAINTENANCE, START, 100, null);

    private DriverAvailabilityQueries availability;

    @BeforeEach
    void setUp() {
        DriverRideActivity activity = new DriverRideActivity() {
            @Override
            public boolean hasActiveRide(UUID driverId) {
                return onRide.contains(driverId);
            }

            @Override
            public Map<UUID, UUID> activeRides(Collection<UUID> driverIds) {
                return driverIds.contains(BUSY) ? Map.of(BUSY, BUSY_RIDE) : Map.of();
            }
        };
        when(activities.orderedStream()).thenAnswer(invocation -> Stream.of(activity));
        when(fleet.listVehicles(VehicleStatus.ACTIVE)).thenReturn(List.of(vehicle(V_FREE), vehicle(V_BUSY)));
        when(fleet.getVehicle(V_FREE)).thenReturn(vehicle(V_FREE));
        when(fleet.getVehicle(V_BUSY)).thenReturn(vehicle(V_BUSY));
        when(fleet.getVehicle(V_MAINTENANCE)).thenReturn(vehicle(V_MAINTENANCE, VehicleStatus.MAINTENANCE));
        availability = new DriverAvailabilityQueries(shifts, fleet, activities);
    }

    @Test
    void onlyDriversOnShiftOnAnActiveVehicleWithoutRideAreAvailable() {
        when(shifts.findByStatus(ShiftStatus.OPEN)).thenReturn(List.of(freeShift, busyShift, maintenanceShift));

        assertThat(availability.availableDrivers())
                .containsExactly(new AvailableDriver(FREE, V_FREE, freeShift.getId()));
    }

    @Test
    void withoutOpenShiftNobodyIsAvailableAndTheFleetIsNotRead() {
        when(shifts.findByStatus(ShiftStatus.OPEN)).thenReturn(List.of());

        assertThat(availability.availableDrivers()).isEmpty();
        verify(fleet, never()).listVehicles(VehicleStatus.ACTIVE);
    }

    @Test
    void anAvailableDriverIsReturnedWithHisLockedShift() {
        when(shifts.findByDriverIdAndStatusForUpdate(FREE, ShiftStatus.OPEN)).thenReturn(Optional.of(freeShift));

        assertThat(availability.lockIfAvailable(FREE)).contains(new AvailableDriver(FREE, V_FREE, freeShift.getId()));
        verify(shifts).findByDriverIdAndStatusForUpdate(FREE, ShiftStatus.OPEN);
    }

    @Test
    void aDriverOffDutyOnARideOrOnAVehicleUnderMaintenanceIsNotAvailable() {
        UUID offDuty = UUID.randomUUID();
        when(shifts.findByDriverIdAndStatusForUpdate(offDuty, ShiftStatus.OPEN)).thenReturn(Optional.empty());
        when(shifts.findByDriverIdAndStatusForUpdate(BUSY, ShiftStatus.OPEN)).thenReturn(Optional.of(busyShift));
        when(shifts.findByDriverIdAndStatusForUpdate(IN_MAINTENANCE, ShiftStatus.OPEN))
                .thenReturn(Optional.of(maintenanceShift));

        assertThat(availability.lockIfAvailable(offDuty)).isEmpty();
        assertThat(availability.lockIfAvailable(BUSY)).isEmpty();
        assertThat(availability.lockIfAvailable(IN_MAINTENANCE)).isEmpty();
    }

    /** Sans implémentation de la SPI (module Courses absent), aucun chauffeur n'a de course active. */
    @Test
    void withoutRideModuleNoDriverIsOnARide() {
        when(activities.orderedStream()).thenAnswer(invocation -> Stream.empty());
        when(shifts.findByStatus(ShiftStatus.OPEN)).thenReturn(List.of(freeShift, busyShift));

        assertThat(availability.availableDrivers()).extracting(AvailableDriver::driverId).containsExactly(FREE, BUSY);
    }

    /** Vue « Flotte en direct » : service ouvert de chaque véhicule et course active de son chauffeur. */
    @Test
    void dutyOfVehiclesGivesTheOpenShiftAndTheActiveRideOfEachVehicle() {
        UUID offDutyVehicle = UUID.randomUUID();
        when(shifts.findByVehicleIdInAndStatus(Set.of(V_FREE, V_BUSY, offDutyVehicle), ShiftStatus.OPEN))
                .thenReturn(List.of(freeShift, busyShift));

        Map<UUID, VehicleDuty> duties = availability.dutyOfVehicles(List.of(V_FREE, V_BUSY, offDutyVehicle));

        assertThat(duties).containsOnlyKeys(V_FREE, V_BUSY);
        assertThat(duties.get(V_FREE)).isEqualTo(new VehicleDuty(V_FREE, freeShift.getId(), FREE, null));
        assertThat(duties.get(V_FREE).onRide()).isFalse();
        assertThat(duties.get(V_BUSY)).isEqualTo(new VehicleDuty(V_BUSY, busyShift.getId(), BUSY, BUSY_RIDE));
        assertThat(duties.get(V_BUSY).onRide()).isTrue();
    }

    @Test
    void dutyOfNoVehicleReadsNothing() {
        assertThat(availability.dutyOfVehicles(List.of())).isEmpty();
        verify(shifts, never()).findByVehicleIdInAndStatus(any(), any());
    }

    @Test
    void withoutOpenShiftNoRideIsRead() {
        when(shifts.findByVehicleIdInAndStatus(Set.of(V_FREE), ShiftStatus.OPEN)).thenReturn(List.of());

        assertThat(availability.dutyOfVehicles(List.of(V_FREE))).isEmpty();
        verify(activities, never()).orderedStream();
    }

    @Test
    void theRule() {
        assertThat(DriverAvailabilityQueries.isAvailable(VehicleStatus.ACTIVE, false)).isTrue();
        assertThat(DriverAvailabilityQueries.isAvailable(VehicleStatus.ACTIVE, true)).isFalse();
        assertThat(DriverAvailabilityQueries.isAvailable(VehicleStatus.MAINTENANCE, false)).isFalse();
        assertThat(DriverAvailabilityQueries.isAvailable(VehicleStatus.RETIRED, false)).isFalse();
        assertThat(DriverAvailabilityQueries.isAvailable(null, false)).isFalse();
    }

    private static Vehicle vehicle(UUID id) {
        return vehicle(id, VehicleStatus.ACTIVE);
    }

    private static Vehicle vehicle(UUID id, VehicleStatus status) {
        return new Vehicle(id, "ZG-" + id.toString().substring(32), null, "Modèle fictif", 3, 1000, status, null, START);
    }
}
