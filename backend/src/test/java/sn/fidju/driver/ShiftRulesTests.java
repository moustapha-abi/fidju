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
    void anOdometerMayEqualButNotFallBelowTheLastValidReading() {
        assertThatCode(() -> ShiftRules.requireNotBelowLastReading(1_350, 1_350)).doesNotThrowAnyException();
        assertThatCode(() -> ShiftRules.requireNotBelowLastReading(1_351, 1_350)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ShiftRules.requireNotBelowLastReading(1_349, 1_350))
                .isInstanceOfSatisfying(DriverException.class, e ->
                        assertThat(e.code()).isEqualTo(DriverErrorCode.ODOMETER_INVALID));
    }

    /** La fin ne peut pas passer sous le début, même entre deux relevés voisins plus bas (relevé daté dans le futur). */
    @Test
    void anEndBelowTheStartOfTheShiftIsRefusedEvenAboveTheLastValidReading() {
        assertThatCode(() -> ShiftRules.requireNotBelowShiftStart(1_500, 1_500)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ShiftRules.requireNotBelowShiftStart(1_499, 1_500))
                .isInstanceOfSatisfying(DriverException.class, e ->
                        assertThat(e.code()).isEqualTo(DriverErrorCode.ODOMETER_INVALID));
    }

    @Test
    void aCorrectionMovesTheStartOrTheEndOfAShiftWithinItsOtherReading() {
        ShiftEntity open = shift(1_300);
        assertThat(open.odometerCorrected(true, 1_200)).isTrue();
        assertThat(open.startOdometerKm()).isEqualTo(1_200);
        assertThatThrownBy(() -> open.odometerCorrected(false, 1_250)).isInstanceOf(IllegalStateException.class);

        ShiftEntity closed = shift(1_300);
        closed.close(T0.plusSeconds(3_600), 1_350, null);
        assertThat(closed.odometerCorrected(false, 1_340)).isTrue();
        assertThat(closed.endOdometerKm()).isEqualTo(1_340L);
        // Refusées sans rien changer : la fin passerait sous le début.
        assertThat(closed.odometerCorrected(true, 1_341)).isFalse();
        assertThat(closed.odometerCorrected(false, 1_299)).isFalse();
        assertThat(closed.startOdometerKm()).isEqualTo(1_300);
        assertThat(closed.endOdometerKm()).isEqualTo(1_340L);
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
