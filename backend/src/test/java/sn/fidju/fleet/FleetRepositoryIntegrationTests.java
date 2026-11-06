package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.IdGenerator;

/**
 * Dépôts du module sur la vraie base (schéma validé par Hibernate au démarrage, {@code ddl-auto=validate}). Chaque test
 * tourne dans une transaction annulée à la fin, sur des tables vidées au début de cette transaction : la base de test
 * est partagée avec les autres classes, qui y laissent leurs lignes.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestDatabaseConfiguration.class)
class FleetRepositoryIntegrationTests {

    private static final Instant NOW = Instant.parse("2026-10-28T09:00:00.123Z");

    private final IdGenerator ids = new IdGenerator();

    @Autowired
    private VehicleRepository vehicles;

    @Autowired
    private TabletRepository tablets;

    @Autowired
    private MaintenancePlanRepository plans;

    @Autowired
    private EntityManager entityManager;

    @BeforeEach
    void emptyTables() {
        // Les services (module driver) référencent les véhicules (shifts_vehicle_fk) : supprimés d'abord, en SQL
        // puisque leur dépôt est interne au module driver.
        // Les créneaux planifiés (V12) référencent les véhicules et les services : supprimés d'abord.
        entityManager.createNativeQuery("DELETE FROM fidju.planned_shift_changes").executeUpdate();
        entityManager.createNativeQuery("DELETE FROM fidju.planned_shifts").executeUpdate();
        entityManager.createNativeQuery("DELETE FROM fidju.cash_handover_validations").executeUpdate();
        entityManager.createNativeQuery("DELETE FROM fidju.cash_handovers").executeUpdate();
        entityManager.createNativeQuery("DELETE FROM fidju.shifts").executeUpdate();
        entityManager.createNativeQuery("DELETE FROM fidju.odometer_readings").executeUpdate();
        plans.deleteAllInBatch();
        tablets.deleteAllInBatch();
        vehicles.deleteAllInBatch();
    }

    @Test
    void vehicleRoundTripKeepsEveryField() {
        UUID id = ids.newId();
        vehicles.saveAndFlush(VehicleEntity.create(
                id, new NewVehicle("DK-1234-A", "T1", "Bajaj RE", 3, 1200, VehicleStatus.MAINTENANCE), NOW));
        entityManager.clear();

        Vehicle read = vehicles.findById(id).orElseThrow().toView(null);

        assertThat(read).isEqualTo(
                new Vehicle(id, "DK-1234-A", "T1", "Bajaj RE", 3, 1200, VehicleStatus.MAINTENANCE, null, NOW));
    }

    @Test
    void readEntityIsNoLongerNew() {
        UUID id = ids.newId();
        vehicles.saveAndFlush(VehicleEntity.create(id, vehicle("DK-1"), NOW));
        entityManager.clear();

        assertThat(vehicles.findById(id).orElseThrow().isNew()).isFalse();
    }

    @Test
    void plateLookupIgnoresCase() {
        UUID id = ids.newId();
        vehicles.saveAndFlush(VehicleEntity.create(id, vehicle("DK-1234-A"), NOW));

        assertThat(vehicles.existsByPlateNumberIgnoreCase("dk-1234-a")).isTrue();
        assertThat(vehicles.existsByPlateNumberIgnoreCaseAndIdNot("dk-1234-a", id)).isFalse();
        assertThat(vehicles.existsByPlateNumberIgnoreCaseAndIdNot("dk-1234-a", ids.newId())).isTrue();
        assertThat(vehicles.existsByPlateNumberIgnoreCase("DK-9999-Z")).isFalse();
    }

    @Test
    void duplicatePlateIsRefusedByTheDatabaseWithItsConstraintName() {
        vehicles.saveAndFlush(VehicleEntity.create(ids.newId(), vehicle("DK-1234-A"), NOW));

        assertThatThrownBy(() -> vehicles.saveAndFlush(VehicleEntity.create(ids.newId(), vehicle("dk-1234-a"), NOW)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(e -> assertThat(FleetService.translate((DataIntegrityViolationException) e))
                        .isInstanceOfSatisfying(FleetException.class,
                                f -> assertThat(f.code()).isEqualTo(FleetErrorCode.VEHICLE_PLATE_ALREADY_EXISTS)));
    }

    @Test
    void vehiclesAreFilteredByStatusAndSortedByPlate() {
        vehicles.saveAndFlush(VehicleEntity.create(ids.newId(), vehicle("ZG-3"), NOW));
        vehicles.saveAndFlush(VehicleEntity.create(ids.newId(), vehicle("ZG-1"), NOW));
        vehicles.saveAndFlush(VehicleEntity.create(
                ids.newId(), new NewVehicle("ZG-2", null, "Bajaj", 3, 0, VehicleStatus.RETIRED), NOW));

        Sort byPlate = Sort.by("plateNumber");
        assertThat(vehicles.findAll(byPlate)).extracting(VehicleEntity::plateNumber).containsExactly("ZG-1", "ZG-2", "ZG-3");
        assertThat(vehicles.findByStatus(VehicleStatus.ACTIVE, byPlate))
                .extracting(VehicleEntity::plateNumber)
                .containsExactly("ZG-1", "ZG-3");
    }

    @Test
    void lockingReadFindsTheRows() {
        UUID vehicleId = ids.newId();
        UUID tabletId = ids.newId();
        vehicles.saveAndFlush(VehicleEntity.create(vehicleId, vehicle("DK-1"), NOW));
        tablets.saveAndFlush(TabletEntity.create(tabletId, tablet("356938035643809"), NOW));
        entityManager.clear();

        assertThat(vehicles.findByIdForUpdate(vehicleId)).isPresent();
        assertThat(tablets.findByIdForUpdate(tabletId)).isPresent();
        assertThat(vehicles.findByIdForUpdate(ids.newId())).isEmpty();
    }

    @Test
    void tabletsAreFoundByVehicleAndFilteredByAssociation() {
        UUID vehicleId = ids.newId();
        vehicles.saveAndFlush(VehicleEntity.create(vehicleId, vehicle("DK-1"), NOW));
        TabletEntity older = TabletEntity.create(ids.newId(), tablet("356938035643809"), NOW);
        TabletEntity newer = TabletEntity.create(ids.newId(), tablet("356938035643810"), NOW.plusSeconds(60));
        older.assignTo(vehicleId, NOW.plusSeconds(120));
        tablets.saveAndFlush(older);
        tablets.saveAndFlush(newer);
        entityManager.clear();

        Sort newestFirst = Sort.by(Sort.Order.desc("createdAt"));
        assertThat(tablets.findByVehicleId(vehicleId)).map(TabletEntity::getId).contains(older.getId());
        assertThat(tablets.findByVehicleIdIn(List.of(vehicleId))).extracting(TabletEntity::getId).containsExactly(older.getId());
        assertThat(tablets.findByVehicleIdIsNotNull(newestFirst)).extracting(TabletEntity::getId).containsExactly(older.getId());
        assertThat(tablets.findByVehicleIdIsNull(newestFirst)).extracting(TabletEntity::getId).containsExactly(newer.getId());
        assertThat(tablets.findAll(newestFirst)).extracting(TabletEntity::getId).containsExactly(newer.getId(), older.getId());
        assertThat(tablets.existsByImei("356938035643809")).isTrue();
        assertThat(tablets.findById(older.getId()).orElseThrow().toView().associatedAt()).isEqualTo(NOW.plusSeconds(120));
    }

    @Test
    void secondTabletOnTheSameVehicleIsRefusedByTheDatabase() {
        UUID vehicleId = ids.newId();
        vehicles.saveAndFlush(VehicleEntity.create(vehicleId, vehicle("DK-1"), NOW));
        TabletEntity first = TabletEntity.create(ids.newId(), tablet("356938035643809"), NOW);
        TabletEntity second = TabletEntity.create(ids.newId(), tablet("356938035643810"), NOW);
        first.assignTo(vehicleId, NOW);
        second.assignTo(vehicleId, NOW);
        tablets.saveAndFlush(first);

        assertThatThrownBy(() -> tablets.saveAndFlush(second))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(e -> assertThat(FleetService.translate((DataIntegrityViolationException) e))
                        .isInstanceOfSatisfying(FleetException.class,
                                f -> assertThat(f.code()).isEqualTo(FleetErrorCode.TABLET_ALREADY_ASSOCIATED)));
    }

    // ---------------------------------------------------------------- plans d'entretien (V7)

    @Test
    void maintenancePlanRoundTripKeepsEveryFieldAndAbsentValues() {
        UUID vehicleId = ids.newId();
        vehicles.saveAndFlush(VehicleEntity.create(vehicleId, vehicle("DK-1"), NOW));
        UUID full = ids.newId();
        UUID bare = ids.newId();
        plans.saveAndFlush(MaintenancePlanEntity.create(full, new NewMaintenancePlan(
                vehicleId, "Révision", 10_000L, LocalDate.of(2027, 5, 1), 10_000L, 180, 500L, 15), NOW));
        plans.saveAndFlush(MaintenancePlanEntity.create(
                bare, new NewMaintenancePlan(vehicleId, "Freins", null, LocalDate.of(2026, 12, 1), null, null, null,
                        null), NOW));
        entityManager.clear();

        LocalDate today = LocalDate.of(2026, 11, 10);
        assertThat(plans.findById(full).orElseThrow().toView(1_200, today)).isEqualTo(new MaintenancePlan(
                full, vehicleId, "Révision", 10_000L, LocalDate.of(2027, 5, 1), 10_000L, 180, 500L, 15, 8_800L,
                MaintenanceDueStatus.UPCOMING, true, null, NOW));
        assertThat(plans.findById(bare).orElseThrow().toView(1_200, today)).isEqualTo(new MaintenancePlan(
                bare, vehicleId, "Freins", null, LocalDate.of(2026, 12, 1), null, null, null, null, null,
                MaintenanceDueStatus.UPCOMING, true, null, NOW));
        assertThat(plans.findById(full).orElseThrow().isNew()).isFalse();
        assertThat(plans.findByIdForUpdate(full)).isPresent();
        assertThat(plans.findByIdForUpdate(ids.newId())).isEmpty();
    }

    @Test
    void maintenancePlansAreFilteredByVehicleAndActivity() {
        UUID first = ids.newId();
        UUID second = ids.newId();
        vehicles.saveAndFlush(VehicleEntity.create(first, vehicle("DK-1"), NOW));
        vehicles.saveAndFlush(VehicleEntity.create(second, vehicle("DK-2"), NOW));
        MaintenancePlanEntity active = MaintenancePlanEntity.create(ids.newId(), plan(first), NOW);
        MaintenancePlanEntity inactive = MaintenancePlanEntity.create(ids.newId(), plan(first), NOW);
        inactive.apply(MaintenancePlanChanges.none().withActive(false));
        MaintenancePlanEntity other = MaintenancePlanEntity.create(ids.newId(), plan(second), NOW);
        plans.saveAndFlush(active);
        plans.saveAndFlush(inactive);
        plans.saveAndFlush(other);
        entityManager.clear();

        assertThat(plans.findByVehicleId(first)).extracting(MaintenancePlanEntity::getId)
                .containsExactlyInAnyOrder(active.getId(), inactive.getId());
        assertThat(plans.findByActive(false)).extracting(MaintenancePlanEntity::getId)
                .containsExactly(inactive.getId());
        assertThat(plans.findByActive(true)).extracting(MaintenancePlanEntity::getId)
                .containsExactlyInAnyOrder(active.getId(), other.getId());
        assertThat(plans.findByVehicleIdAndActive(first, true)).extracting(MaintenancePlanEntity::getId)
                .containsExactly(active.getId());
    }

    @Test
    void aMaintenancePlanRequiresAnExistingVehicle() {
        assertThatThrownBy(() -> plans.saveAndFlush(MaintenancePlanEntity.create(ids.newId(), plan(ids.newId()), NOW)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("maintenance_plans_vehicle_fk");
    }

    private static NewMaintenancePlan plan(UUID vehicleId) {
        return new NewMaintenancePlan(vehicleId, "Vidange", 5_000L, null, null, null, null, null);
    }

    private static NewVehicle vehicle(String plate) {
        return new NewVehicle(plate, null, "Bajaj", 3, 0, null);
    }

    private static NewTablet tablet(String imei) {
        return new NewTablet(imei, "Galaxy Tab A9", "770000001", null);
    }
}
