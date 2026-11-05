package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Règles de saisie et d'association, sans base de données. */
class FleetEntitiesTests {

    private static final Instant NOW = Instant.parse("2026-10-28T09:00:00.123Z");
    private static final UUID VEHICLE_ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final UUID OTHER_VEHICLE_ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000002");

    static NewVehicle vehicle() {
        return new NewVehicle("DK-1234-A", "T1", "Bajaj RE", 3, 1200, null);
    }

    static NewTablet tablet() {
        return new NewTablet("356938035643809", "Galaxy Tab A9", "+221770000001", "1.0.0");
    }

    @Nested
    class Vehicles {

        @Test
        void newVehicleIsActiveByDefaultAndKeepsItsFields() {
            Vehicle view = VehicleEntity.create(VEHICLE_ID, vehicle(), NOW).toView(null);

            assertThat(view).isEqualTo(
                    new Vehicle(VEHICLE_ID, "DK-1234-A", "T1", "Bajaj RE", 3, 1200, VehicleStatus.ACTIVE, null, NOW));
        }

        @Test
        void givenStatusIsKept() {
            NewVehicle request = new NewVehicle("DK-1", null, "Bajaj", 3, 0, VehicleStatus.MAINTENANCE);

            assertThat(VehicleEntity.create(VEHICLE_ID, request, NOW).status()).isEqualTo(VehicleStatus.MAINTENANCE);
        }

        @Test
        void textsAreStrippedAndEmptyFleetNumberIsAbsent() {
            NewVehicle request = new NewVehicle("  DK-1  ", "   ", " Bajaj ", 3, 0, null);

            Vehicle view = VehicleEntity.create(VEHICLE_ID, request, NOW).toView(null);

            assertThat(view.plateNumber()).isEqualTo("DK-1");
            assertThat(view.fleetNumber()).isNull();
            assertThat(view.model()).isEqualTo("Bajaj");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "123456789012345678901"})
        void invalidPlateNumberIsRefused(String plate) {
            assertInvalid(() -> VehicleEntity.create(VEHICLE_ID, new NewVehicle(plate, null, "Bajaj", 3, 0, null), NOW),
                    "plateNumber");
        }

        @Test
        void tooLongFleetNumberIsRefused() {
            assertInvalid(() -> VehicleEntity.create(
                            VEHICLE_ID, new NewVehicle("DK-1", "12345678901", "Bajaj", 3, 0, null), NOW),
                    "fleetNumber");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" "})
        void missingModelIsRefused(String model) {
            assertInvalid(() -> VehicleEntity.create(VEHICLE_ID, new NewVehicle("DK-1", null, model, 3, 0, null), NOW),
                    "model");
        }

        @ParameterizedTest
        @ValueSource(ints = {0, -1})
        void seatCapacityBelowOneIsRefused(int capacity) {
            assertInvalid(() -> VehicleEntity.create(
                            VEHICLE_ID, new NewVehicle("DK-1", null, "Bajaj", capacity, 0, null), NOW),
                    "seatCapacity");
        }

        @Test
        void negativeOdometerIsRefused() {
            assertInvalid(() -> VehicleEntity.create(VEHICLE_ID, new NewVehicle("DK-1", null, "Bajaj", 3, -1, null), NOW),
                    "odometerKm");
        }

        @Test
        void changesApplyOnlyPresentFields() {
            VehicleEntity entity = VehicleEntity.create(VEHICLE_ID, vehicle(), NOW);

            entity.apply(VehicleChanges.none().withModel("Piaggio Ape").withStatus(VehicleStatus.MAINTENANCE));

            Vehicle view = entity.toView(null);
            assertThat(view.plateNumber()).isEqualTo("DK-1234-A");
            assertThat(view.fleetNumber()).isEqualTo("T1");
            assertThat(view.model()).isEqualTo("Piaggio Ape");
            assertThat(view.seatCapacity()).isEqualTo(3);
            assertThat(view.status()).isEqualTo(VehicleStatus.MAINTENANCE);
        }

        @Test
        void fleetNumberCanBeCleared() {
            VehicleEntity entity = VehicleEntity.create(VEHICLE_ID, vehicle(), NOW);

            entity.apply(VehicleChanges.none().withFleetNumber(null));

            assertThat(entity.toView(null).fleetNumber()).isNull();
        }

        @Test
        void invalidChangeLeavesTheVehicleUnchanged() {
            VehicleEntity entity = VehicleEntity.create(VEHICLE_ID, vehicle(), NOW);

            assertInvalid(() -> entity.apply(VehicleChanges.none().withModel("Piaggio").withSeatCapacity(0)),
                    "seatCapacity");

            assertThat(entity.toView(null).model()).isEqualTo("Bajaj RE");
        }

        @Test
        void onlyLeavingActiveOrSwitchingOutOfServiceTakesOutOfService() {
            assertThat(VehicleEntity.takesOutOfService(VehicleStatus.ACTIVE, VehicleStatus.MAINTENANCE)).isTrue();
            assertThat(VehicleEntity.takesOutOfService(VehicleStatus.ACTIVE, VehicleStatus.RETIRED)).isTrue();
            assertThat(VehicleEntity.takesOutOfService(VehicleStatus.MAINTENANCE, VehicleStatus.RETIRED)).isTrue();
            assertThat(VehicleEntity.takesOutOfService(VehicleStatus.MAINTENANCE, VehicleStatus.MAINTENANCE)).isFalse();
            assertThat(VehicleEntity.takesOutOfService(VehicleStatus.MAINTENANCE, VehicleStatus.ACTIVE)).isFalse();
            assertThat(VehicleEntity.takesOutOfService(VehicleStatus.ACTIVE, null)).isFalse();
        }

        @Test
        void plateComparisonIgnoresCase() {
            VehicleEntity entity = VehicleEntity.create(VEHICLE_ID, vehicle(), NOW);

            assertThat(entity.isOtherPlate("dk-1234-a")).isFalse();
            assertThat(entity.isOtherPlate("DK-9999-Z")).isTrue();
        }

        @Test
        void newEntityIsNewUntilPersisted() {
            VehicleEntity entity = VehicleEntity.create(VEHICLE_ID, vehicle(), NOW);
            assertThat(entity.isNew()).isTrue();

            entity.markPersisted();

            assertThat(entity.isNew()).isFalse();
        }
    }

    @Nested
    class Tablets {

        @Test
        void newTabletIsFree() {
            Tablet view = TabletEntity.create(VEHICLE_ID, tablet(), NOW).toView();

            assertThat(view.vehicleId()).isNull();
            assertThat(view.associatedAt()).isNull();
            assertThat(view.imei()).isEqualTo("356938035643809");
            assertThat(view.simNumber()).isEqualTo("+221770000001");
            assertThat(view.appVersion()).isEqualTo("1.0.0");
            assertThat(view.createdAt()).isEqualTo(NOW);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"35693803564380", "3569380356438090", "35693803564380A", "356 938035643809"})
        void imeiMustBeFifteenDigits(String imei) {
            assertInvalid(() -> TabletEntity.create(VEHICLE_ID, new NewTablet(imei, "Tab", "770000001", null), NOW),
                    "imei");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"  ", "123456789012345678901"})
        void invalidSimNumberIsRefused(String sim) {
            assertInvalid(() -> TabletEntity.create(
                            VEHICLE_ID, new NewTablet("356938035643809", "Tab", sim, null), NOW),
                    "simNumber");
        }

        @Test
        void tooLongAppVersionIsRefused() {
            assertInvalid(() -> TabletEntity.create(
                            VEHICLE_ID, new NewTablet("356938035643809", "Tab", "770000001", "x".repeat(31)), NOW),
                    "appVersion");
        }

        @Test
        void changesApplyOnlyPresentFields() {
            TabletEntity entity = TabletEntity.create(VEHICLE_ID, tablet(), NOW);

            entity.apply(new TabletChanges(null, "+221770000099", null));

            Tablet view = entity.toView();
            assertThat(view.model()).isEqualTo("Galaxy Tab A9");
            assertThat(view.simNumber()).isEqualTo("+221770000099");
            assertThat(view.appVersion()).isEqualTo("1.0.0");
        }

        @Test
        void assignmentRecordsVehicleAndDate() {
            TabletEntity entity = TabletEntity.create(VEHICLE_ID, tablet(), NOW);
            Instant at = NOW.plusSeconds(60);

            assertThat(entity.assignTo(OTHER_VEHICLE_ID, at)).isTrue();

            assertThat(entity.toView().vehicleId()).isEqualTo(OTHER_VEHICLE_ID);
            assertThat(entity.toView().associatedAt()).isEqualTo(at);
        }

        @Test
        void assigningToTheSameVehicleHasNoEffect() {
            TabletEntity entity = TabletEntity.create(VEHICLE_ID, tablet(), NOW);
            entity.assignTo(OTHER_VEHICLE_ID, NOW);

            assertThat(entity.assignTo(OTHER_VEHICLE_ID, NOW.plusSeconds(60))).isFalse();

            assertThat(entity.toView().associatedAt()).isEqualTo(NOW);
        }

        @Test
        void aTabletIsAssociatedWithOneVehicleAtATime() {
            TabletEntity entity = TabletEntity.create(VEHICLE_ID, tablet(), NOW);
            entity.assignTo(OTHER_VEHICLE_ID, NOW);

            assertThatThrownBy(() -> entity.assignTo(VEHICLE_ID, NOW))
                    .isInstanceOf(FleetException.class)
                    .extracting(e -> ((FleetException) e).code())
                    .isEqualTo(FleetErrorCode.TABLET_ALREADY_ASSOCIATED);
            assertThat(entity.toView().vehicleId()).isEqualTo(OTHER_VEHICLE_ID);
        }

        @Test
        void unassignmentFreesTheTabletAndIsIdempotent() {
            TabletEntity entity = TabletEntity.create(VEHICLE_ID, tablet(), NOW);
            entity.assignTo(OTHER_VEHICLE_ID, NOW);

            assertThat(entity.unassign()).isTrue();
            assertThat(entity.unassign()).isFalse();

            assertThat(entity.toView().vehicleId()).isNull();
            assertThat(entity.toView().associatedAt()).isNull();
        }

        @Test
        void revocationKeepsTheFirstDateAndTheAssociation() {
            TabletEntity entity = TabletEntity.create(VEHICLE_ID, tablet(), NOW);
            entity.assignTo(OTHER_VEHICLE_ID, NOW);

            assertThat(entity.revoke(NOW.plusSeconds(60))).isTrue();
            assertThat(entity.revoke(NOW.plusSeconds(120))).isFalse();

            Tablet view = entity.toView();
            assertThat(view.revokedAt()).isEqualTo(NOW.plusSeconds(60));
            assertThat(view.vehicleId()).isEqualTo(OTHER_VEHICLE_ID);
            assertThat(view.associatedAt()).isEqualTo(NOW);
        }

        @Test
        void aRevokedTabletRefusesAnyAssociationButCanBeUnassigned() {
            TabletEntity entity = TabletEntity.create(VEHICLE_ID, tablet(), NOW);
            entity.assignTo(OTHER_VEHICLE_ID, NOW);
            entity.revoke(NOW);

            for (UUID vehicle : new UUID[] {OTHER_VEHICLE_ID, VEHICLE_ID}) {
                assertThatThrownBy(() -> entity.assignTo(vehicle, NOW))
                        .isInstanceOf(FleetException.class)
                        .extracting(e -> ((FleetException) e).code())
                        .isEqualTo(FleetErrorCode.TABLET_REVOKED_NOT_ASSIGNABLE);
            }
            assertThat(entity.unassign()).isTrue();
            assertThat(entity.toView().revokedAt()).isEqualTo(NOW);
        }
    }

    /** Caractères de contrôle Unicode (catégorie Cc) refusés dans tous les textes, même en début ou en fin (C58). */
    @Nested
    class ControlCharacters {

        @ParameterizedTest
        @ValueSource(strings = {"DK\u00001", "DK\n1", "DK-1\n", "\tDK-1", "DK\u007F1", "DK\u00851"})
        void plateNumberWithAControlCharacterIsRefused(String plate) {
            assertInvalid(() -> FleetRules.plateNumber(plate), "plateNumber");
        }

        @ParameterizedTest
        @ValueSource(strings = {"T\u00001", "T\n1"})
        void everyOtherTextRefusesControlCharacters(String text) {
            assertInvalid(() -> FleetRules.fleetNumber(text), "fleetNumber");
            assertInvalid(() -> FleetRules.model(text), "model");
            assertInvalid(() -> FleetRules.simNumber(text), "simNumber");
            assertInvalid(() -> FleetRules.appVersion(text), "appVersion");
        }

        @Test
        void imeiWithATrailingNewLineIsRefused() {
            assertInvalid(() -> FleetRules.imei("356938035643809\n"), "imei");
            assertInvalid(() -> FleetRules.imei("35693803564380\u00009"), "imei");
        }

        @Test
        void updatesRefuseControlCharactersToo() {
            VehicleEntity vehicle = VehicleEntity.create(VEHICLE_ID, vehicle(), NOW);
            TabletEntity tablet = TabletEntity.create(VEHICLE_ID, tablet(), NOW);

            assertInvalid(() -> vehicle.apply(VehicleChanges.none().withModel("Bajaj\nRE")), "model");
            assertInvalid(() -> tablet.apply(new TabletChanges(null, "77000\u00000001", null)), "simNumber");
            assertThat(vehicle.toView(null).model()).isEqualTo("Bajaj RE");
        }

        @Test
        void spacesAndAccentsRemainAccepted() {
            assertThat(FleetRules.plateNumber("  DK 1234 A  ")).isEqualTo("DK 1234 A");
            assertThat(FleetRules.model("Bajaj RE Compact – édition 2026")).isEqualTo("Bajaj RE Compact – édition 2026");
        }
    }

    static void assertInvalid(Runnable action, String field) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(FleetException.class, e -> {
                    assertThat(e.code()).isEqualTo(FleetErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                });
    }
}
