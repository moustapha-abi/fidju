package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.time.Instant;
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
    private EntityManager entityManager;

    @BeforeEach
    void emptyTables() {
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

    private static NewVehicle vehicle(String plate) {
        return new NewVehicle(plate, null, "Bajaj", 3, 0, null);
    }

    private static NewTablet tablet(String imei) {
        return new NewTablet(imei, "Galaxy Tab A9", "770000001", null);
    }
}
