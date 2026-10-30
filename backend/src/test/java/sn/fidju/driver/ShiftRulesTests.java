package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;

/** Règles des services, sans base. */
class ShiftRulesTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final Instant T0 = Instant.parse("2026-10-30T07:00:00Z");

    private static Vehicle vehicle(long odometerKm, VehicleStatus status) {
        return new Vehicle(VEHICLE, "ZG-001", "T1", "Bajaj RE", 3, odometerKm, status, null, T0);
    }

    private static ShiftEntity shift(long startKm) {
        return ShiftEntity.of(UUID.randomUUID(), UUID.randomUUID(), VEHICLE, T0, startKm, null);
    }

    @Test
    void odometerIsRequiredAndNeverNegative() {
        assertThat(ShiftRules.odometerKm("startOdometerKm", 0L)).isZero();
        assertThat(ShiftRules.odometerKm("startOdometerKm", 12_345L)).isEqualTo(12_345L);
        assertThatThrownBy(() -> ShiftRules.odometerKm("startOdometerKm", null))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("startOdometerKm");
                });
        assertThatThrownBy(() -> ShiftRules.odometerKm("endOdometerKm", -1L))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("endOdometerKm");
                });
    }

    @Test
    void onlyAnActiveVehicleCanReceiveAShift() {
        assertThatCode(() -> ShiftRules.requireAvailable(vehicle(0, VehicleStatus.ACTIVE))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(value = VehicleStatus.class, names = {"MAINTENANCE", "RETIRED"})
    void aVehicleThatIsNotActiveIsNotAvailable(VehicleStatus status) {
        assertThatThrownBy(() -> ShiftRules.requireAvailable(vehicle(0, status)))
                .isInstanceOfSatisfying(DriverException.class, e ->
                        assertThat(e.code()).isEqualTo(DriverErrorCode.VEHICLE_NOT_AVAILABLE));
    }

    @Test
    void lastKnownOdometerIsTheFleetValueWithoutAnyShift() {
        assertThat(ShiftRules.lastKnownOdometerKm(vehicle(1_200, VehicleStatus.ACTIVE), null)).isEqualTo(1_200);
    }

    @Test
    void lastKnownOdometerIsTheEndOfTheLastShiftWhenItIsHigher() {
        ShiftEntity last = shift(1_300);
        last.close(T0.plusSeconds(3_600), 1_350, null);
        assertThat(ShiftRules.lastKnownOdometerKm(vehicle(1_200, VehicleStatus.ACTIVE), last)).isEqualTo(1_350);
    }

    @Test
    void lastKnownOdometerKeepsTheFleetValueWhenItIsHigher() {
        ShiftEntity last = shift(100);
        last.close(T0.plusSeconds(3_600), 150, null);
        assertThat(ShiftRules.lastKnownOdometerKm(vehicle(1_200, VehicleStatus.ACTIVE), last)).isEqualTo(1_200);
    }

    @Test
    void lastKnownOdometerOfAnOpenShiftIsItsStart() {
        assertThat(ShiftRules.lastKnownOdometerKm(vehicle(0, VehicleStatus.ACTIVE), shift(500))).isEqualTo(500);
    }

    @Test
    void startMayEqualButNotFallBelowTheLastKnownOdometer() {
        assertThatCode(() -> ShiftRules.requireStartNotBelow(1_350, 1_350)).doesNotThrowAnyException();
        assertThatCode(() -> ShiftRules.requireStartNotBelow(1_351, 1_350)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ShiftRules.requireStartNotBelow(1_349, 1_350))
                .isInstanceOfSatisfying(DriverException.class, e ->
                        assertThat(e.code()).isEqualTo(DriverErrorCode.ODOMETER_INVALID));
    }

    @Test
    void endMayEqualButNotFallBelowTheStart() {
        assertThatCode(() -> ShiftRules.requireEndNotBelowStart(500, 500)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ShiftRules.requireEndNotBelowStart(499, 500))
                .isInstanceOfSatisfying(DriverException.class, e ->
                        assertThat(e.code()).isEqualTo(DriverErrorCode.ODOMETER_INVALID));
    }

    @Test
    void pageLimitIsBetweenOneAndOneHundredAndTwentyByDefault() {
        assertThat(ShiftRules.pageLimit(null)).isEqualTo(20);
        assertThat(ShiftRules.pageLimit(1)).isEqualTo(1);
        assertThat(ShiftRules.pageLimit(100)).isEqualTo(100);
        for (int invalid : new int[] {0, -1, 101}) {
            assertThatThrownBy(() -> ShiftRules.pageLimit(invalid))
                    .isInstanceOfSatisfying(DriverException.class, e -> assertThat(e.field()).isEqualTo("limit"));
        }
    }

    @Test
    void receivedInstantsAreTruncatedToTheMillisecond() {
        assertThat(ShiftRules.truncated(Instant.parse("2026-10-30T07:00:00.123456789Z")))
                .isEqualTo(Instant.parse("2026-10-30T07:00:00.123Z"));
        assertThat(ShiftRules.truncated(null)).isNull();
    }

    @Test
    void errorCodesCarryTheStatusOfTheContract() {
        assertThat(DriverErrorCode.VALIDATION_ERROR.httpStatus()).isEqualTo(400);
        assertThat(DriverErrorCode.IDEMPOTENCY_KEY_MISSING.httpStatus()).isEqualTo(400);
        assertThat(DriverErrorCode.RESOURCE_NOT_FOUND.httpStatus()).isEqualTo(404);
        assertThat(DriverErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS.httpStatus()).isEqualTo(409);
        assertThat(DriverErrorCode.VEHICLE_IN_SHIFT.httpStatus()).isEqualTo(409);
        assertThat(DriverErrorCode.VEHICLE_NOT_AVAILABLE.httpStatus()).isEqualTo(409);
        assertThat(DriverErrorCode.SHIFT_ALREADY_OPEN.httpStatus()).isEqualTo(409);
        assertThat(DriverErrorCode.NO_OPEN_SHIFT.httpStatus()).isEqualTo(409);
        assertThat(DriverErrorCode.IDEMPOTENCY_KEY_REUSED.httpStatus()).isEqualTo(422);
        assertThat(DriverErrorCode.ODOMETER_INVALID.httpStatus()).isEqualTo(422);
    }
}
