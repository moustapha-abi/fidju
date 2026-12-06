package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Service applicatif sur la vraie base, transactions réelles (aucune transaction de test) : chaque appel valide ou
 * annule sa propre transaction, comme en exploitation.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class FleetServiceIntegrationTests {

    private static final UUID MANAGER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000000b1");

    @Autowired
    private FleetService fleet;

    @Autowired
    private OdometerReadingService readings;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SwitchableShiftGuard shiftGuard;

    @BeforeEach
    void emptyTables() {
        // Les services (module driver) et les plans d'entretien référencent les véhicules
        // (shifts_vehicle_fk, maintenance_plans_vehicle_fk) : supprimés d'abord.
        // Les créneaux planifiés (V12) référencent les véhicules et les services : supprimés d'abord.
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
    }

    /** Le compte qui crée un véhicule signe son relevé initial : jeton du gestionnaire de flotte. */
    @BeforeEach
    void signedInAsFleetManager() {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(MANAGER.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_FLEET_MANAGER"))));
    }

    @AfterEach
    void closeShifts() {
        shiftGuard.vehiclesInShift.clear();
        SecurityContextHolder.clearContext();
        // Les relevés initiaux (issue #123) ne doivent pas rester après la classe : ils bloqueraient la suppression des
        // véhicules des autres classes de test (odometer_readings_vehicle_fk).
        emptyTables();
    }

    @Test
    void registersThreeTricyclesWithTheirTablets() {
        for (int i = 1; i <= 3; i++) {
            Vehicle vehicle = fleet.createVehicle(new NewVehicle("ZG-00" + i, "T" + i, "Bajaj RE", 3, 0, null));
            Tablet tablet = fleet.registerTablet(new NewTablet("35693803564380" + i, "Galaxy Tab A9", "77000000" + i, null));
            fleet.assignTablet(tablet.id(), vehicle.id());
        }

        List<Vehicle> listed = fleet.listVehicles(null);
        assertThat(listed).extracting(Vehicle::plateNumber).containsExactly("ZG-001", "ZG-002", "ZG-003");
        assertThat(listed).allSatisfy(vehicle -> {
            assertThat(vehicle.status()).isEqualTo(VehicleStatus.ACTIVE);
            assertThat(vehicle.tabletId()).isNotNull();
            assertThat(fleet.getTablet(vehicle.tabletId()).vehicleId()).isEqualTo(vehicle.id());
        });
        assertThat(fleet.listTablets(true)).hasSize(3);
        assertThat(fleet.listTablets(false)).isEmpty();
    }

    @Test
    void storedDataReadsBackIdentically() {
        Vehicle created = fleet.createVehicle(new NewVehicle("DK-1234-A", "T1", "Bajaj RE", 3, 1200, null));
        Tablet registered = fleet.registerTablet(new NewTablet("356938035643809", "Galaxy Tab A9", "770000001", "1.0.0"));

        assertThat(created.id().version()).isEqualTo(7);
        assertThat(created.createdAt()).isEqualTo(created.createdAt().truncatedTo(ChronoUnit.MILLIS));
        assertThat(fleet.getVehicle(created.id())).isEqualTo(created);
        assertThat(fleet.getTablet(registered.id())).isEqualTo(registered);
    }

    @Test
    void duplicatePlateAndImeiAreRefused() {
        fleet.createVehicle(new NewVehicle("DK-1234-A", null, "Bajaj", 3, 0, null));
        fleet.registerTablet(new NewTablet("356938035643809", "Tab", "770000001", null));

        assertRefused(() -> fleet.createVehicle(new NewVehicle("dk-1234-a", null, "Bajaj", 3, 0, null)),
                FleetErrorCode.VEHICLE_PLATE_ALREADY_EXISTS);
        assertRefused(() -> fleet.registerTablet(new NewTablet("356938035643809", "Tab", "770000002", null)),
                FleetErrorCode.TABLET_IMEI_ALREADY_EXISTS);
        assertThat(fleet.listVehicles(null)).hasSize(1);
        assertThat(fleet.listTablets(null)).hasSize(1);
        // Le refus n'écrit aucun relevé : seul celui du premier véhicule existe.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.odometer_readings", Integer.class)).isEqualTo(1);
    }

    /** Issue #123 : le kilométrage de départ est le premier relevé valide (MANUAL), écrit avec le véhicule. */
    @Test
    void theStartingOdometerIsTheFirstValidReadingOfANewVehicle() {
        Vehicle created = fleet.createVehicle(new NewVehicle("DK-1234-A", "T1", "Bajaj RE", 3, 1200, null));

        List<OdometerReading> history =
                readings.listOdometerReadings(created.id(), null, null, null, null).items();
        assertThat(history).hasSize(1);
        OdometerReading initial = history.get(0);
        assertThat(initial.vehicleId()).isEqualTo(created.id());
        assertThat(initial.odometerKm()).isEqualTo(1200);
        assertThat(initial.source()).isEqualTo(OdometerReadingSource.MANUAL);
        assertThat(initial.status()).isEqualTo(OdometerReadingStatus.VALID);
        assertThat(initial.recordedBy().userId()).isEqualTo(MANAGER);
        assertThat(initial.recordedBy().role()).isEqualTo("FLEET_MANAGER");
        assertThat(initial.recordedAt()).isEqualTo(created.createdAt());
        assertThat(initial.note()).isNull();
        assertThat(initial.shiftId()).isNull();
        assertThat(initial.maintenanceRecordId()).isNull();
        assertThat(initial.correctsReadingId()).isNull();
        assertThat(initial.invalidation()).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.odometer_readings WHERE vehicle_id = ? AND order_key = id"
                                + " AND created_at = recorded_at",
                        Integer.class, created.id()))
                .isEqualTo(1);
        // Le recalcul ne change rien d'autre : la fiche garde le kilométrage saisi, sans plan ni alerte.
        assertThat(fleet.getVehicle(created.id())).isEqualTo(created);
        assertThat(fleet.getVehicle(created.id()).odometerKm()).isEqualTo(1200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.maintenance_plans", Integer.class)).isZero();
    }

    @Test
    void aVehicleCreatedAtZeroKilometresAlsoGetsItsInitialReading() {
        Vehicle created = fleet.createVehicle(new NewVehicle("DK-1234-A", null, "Bajaj RE", 3, 0, null));

        assertThat(readings.listOdometerReadings(created.id(), null, null, null, null).items())
                .singleElement()
                .satisfies(reading -> {
                    assertThat(reading.odometerKm()).isZero();
                    assertThat(reading.status()).isEqualTo(OdometerReadingStatus.VALID);
                });
    }

    @Test
    void aTabletIsAssociatedWithOneVehicleAtATime() {
        UUID first = fleet.createVehicle(new NewVehicle("ZG-001", null, "Bajaj", 3, 0, null)).id();
        UUID second = fleet.createVehicle(new NewVehicle("ZG-002", null, "Bajaj", 3, 0, null)).id();
        UUID tablet = fleet.registerTablet(new NewTablet("356938035643809", "Tab", "770000001", null)).id();
        fleet.assignTablet(tablet, first);

        assertRefused(() -> fleet.assignTablet(tablet, second), FleetErrorCode.TABLET_ALREADY_ASSOCIATED);

        assertThat(fleet.getTablet(tablet).vehicleId()).isEqualTo(first);
        assertThat(fleet.getVehicle(second).tabletId()).isNull();
    }

    @Test
    void aVehicleHasOneTabletAtATime() {
        UUID vehicle = fleet.createVehicle(new NewVehicle("ZG-001", null, "Bajaj", 3, 0, null)).id();
        UUID firstTablet = fleet.registerTablet(new NewTablet("356938035643809", "Tab", "770000001", null)).id();
        UUID secondTablet = fleet.registerTablet(new NewTablet("356938035643810", "Tab", "770000002", null)).id();
        fleet.assignTablet(firstTablet, vehicle);

        assertRefused(() -> fleet.assignTablet(secondTablet, vehicle), FleetErrorCode.TABLET_ALREADY_ASSOCIATED);

        assertThat(fleet.getVehicle(vehicle).tabletId()).isEqualTo(firstTablet);
        assertThat(fleet.getTablet(secondTablet).vehicleId()).isNull();
    }

    @Test
    void reassignmentGoesThroughUnassignment() {
        UUID first = fleet.createVehicle(new NewVehicle("ZG-001", null, "Bajaj", 3, 0, null)).id();
        UUID second = fleet.createVehicle(new NewVehicle("ZG-002", null, "Bajaj", 3, 0, null)).id();
        UUID tablet = fleet.registerTablet(new NewTablet("356938035643809", "Tab", "770000001", null)).id();
        Tablet assigned = fleet.assignTablet(tablet, first);

        assertThat(fleet.assignTablet(tablet, first)).isEqualTo(assigned);
        assertThat(fleet.unassignTablet(tablet).vehicleId()).isNull();
        assertThat(fleet.unassignTablet(tablet).vehicleId()).isNull();
        assertThat(fleet.assignTablet(tablet, second).vehicleId()).isEqualTo(second);
        assertThat(fleet.getVehicle(first).tabletId()).isNull();
    }

    @Test
    void concurrentAssignmentsToTheSameVehicleLetOnlyOneTabletThrough() throws Exception {
        UUID vehicle = fleet.createVehicle(new NewVehicle("ZG-001", null, "Bajaj", 3, 0, null)).id();
        List<UUID> candidates = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            candidates.add(fleet.registerTablet(new NewTablet("35693803564381" + i, "Tab", "77000000" + i, null)).id());
        }

        CountDownLatch start = new CountDownLatch(1);
        Set<UUID> succeeded = ConcurrentHashMap.newKeySet();
        Set<FleetErrorCode> refusals = ConcurrentHashMap.newKeySet();
        ExecutorService pool = Executors.newFixedThreadPool(candidates.size());
        try {
            List<Future<?>> tasks = new ArrayList<>();
            for (UUID tablet : candidates) {
                tasks.add(pool.submit(() -> {
                    start.await();
                    try {
                        fleet.assignTablet(tablet, vehicle);
                        succeeded.add(tablet);
                    } catch (FleetException e) {
                        refusals.add(e.code());
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> task : tasks) {
                task.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(succeeded).hasSize(1);
        assertThat(refusals).containsOnly(FleetErrorCode.TABLET_ALREADY_ASSOCIATED);
        assertThat(fleet.getVehicle(vehicle).tabletId()).isEqualTo(succeeded.iterator().next());
        assertThat(fleet.listTablets(true)).hasSize(1);
    }

    @Test
    void vehicleUpdateKeepsAbsentFieldsAndRefusesATakenPlate() {
        UUID vehicle = fleet.createVehicle(new NewVehicle("ZG-001", "T1", "Bajaj", 3, 0, null)).id();
        fleet.createVehicle(new NewVehicle("ZG-002", null, "Bajaj", 3, 0, null));

        Vehicle updated = fleet.updateVehicle(vehicle, VehicleChanges.none().withSeatCapacity(2).withFleetNumber(null));

        assertThat(updated.seatCapacity()).isEqualTo(2);
        assertThat(updated.fleetNumber()).isNull();
        assertThat(updated.plateNumber()).isEqualTo("ZG-001");
        assertThat(fleet.getVehicle(vehicle)).isEqualTo(updated);
        assertRefused(() -> fleet.updateVehicle(vehicle, VehicleChanges.none().withPlateNumber("zg-002")),
                FleetErrorCode.VEHICLE_PLATE_ALREADY_EXISTS);
    }

    @Test
    void openShiftBlocksMaintenanceAndAssociationChanges() {
        UUID vehicle = fleet.createVehicle(new NewVehicle("ZG-001", null, "Bajaj", 3, 0, null)).id();
        UUID tablet = fleet.registerTablet(new NewTablet("356938035643809", "Tab", "770000001", null)).id();
        fleet.assignTablet(tablet, vehicle);
        shiftGuard.vehiclesInShift.add(vehicle);

        assertRefused(() -> fleet.updateVehicle(vehicle, VehicleChanges.none().withStatus(VehicleStatus.MAINTENANCE)),
                FleetErrorCode.VEHICLE_IN_SHIFT);
        assertRefused(() -> fleet.unassignTablet(tablet), FleetErrorCode.VEHICLE_IN_SHIFT);
        assertThat(fleet.getVehicle(vehicle).status()).isEqualTo(VehicleStatus.ACTIVE);
        assertThat(fleet.getVehicle(vehicle).tabletId()).isEqualTo(tablet);

        shiftGuard.vehiclesInShift.clear();
        assertThat(fleet.updateVehicle(vehicle, VehicleChanges.none().withStatus(VehicleStatus.MAINTENANCE)).status())
                .isEqualTo(VehicleStatus.MAINTENANCE);
    }

    @Test
    void unknownResourcesAreNotFound() {
        UUID unknown = UUID.fromString("0190d0a0-0000-7000-8000-00000000dead");

        assertRefused(() -> fleet.getVehicle(unknown), FleetErrorCode.RESOURCE_NOT_FOUND);
        assertRefused(() -> fleet.getTablet(unknown), FleetErrorCode.RESOURCE_NOT_FOUND);
        assertRefused(() -> fleet.unassignTablet(unknown), FleetErrorCode.RESOURCE_NOT_FOUND);
    }

    private static void assertRefused(ThrowingCallable action, FleetErrorCode code) {
        assertThatThrownBy(action)
                .isInstanceOfSatisfying(FleetException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    /** Services ouverts simulés, en attendant l'implémentation de {@link VehicleShiftGuard} par le module driver. */
    static class SwitchableShiftGuard implements VehicleShiftGuard {

        final Set<UUID> vehiclesInShift = ConcurrentHashMap.newKeySet();

        @Override
        public boolean hasOpenShift(UUID vehicleId) {
            return vehiclesInShift.contains(vehicleId);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ShiftGuardConfiguration {

        @Bean
        SwitchableShiftGuard switchableShiftGuard() {
            return new SwitchableShiftGuard();
        }
    }
}
