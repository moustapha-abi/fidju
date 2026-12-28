package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.driver.ShiftWavePayments.PendingWaveRide;

/**
 * Corps du refus {@code 409} de {@code closeShift} (schéma {@code ShiftCloseProblem} du contrat 3.22.0) : le champ
 * {@code pendingWaveRides} accompagne {@code WAVE_PAYMENT_PENDING} et lui seul, sans donnée du passager.
 */
class ShiftCloseProblemTests {

    private static final String INSTANCE = "/api/v1/driver/shifts/x/close";

    @Test
    void theRefusalNamesEveryPendingRideWithItsAmountAndDeadline() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        Instant deadline = Instant.parse("2026-12-10T10:05:00Z");

        Map<String, Object> body = DriverProblems.body(
                DriverException.wavePaymentPending(List.of(
                        new PendingWaveRide(first, 450, deadline), new PendingWaveRide(second, 500, null))),
                INSTANCE);

        assertThat(body)
                .containsEntry("status", 409)
                .containsEntry("code", "WAVE_PAYMENT_PENDING")
                .containsEntry("instance", INSTANCE);
        assertThat(body.get("pendingWaveRides")).asList().hasSize(2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rides = (List<Map<String, Object>>) body.get("pendingWaveRides");
        assertThat(rides.get(0))
                .containsOnlyKeys("rideId", "amountDueXof", "mobilePaymentDeadlineAt")
                .containsEntry("rideId", first.toString())
                .containsEntry("amountDueXof", 450L)
                .containsEntry("mobilePaymentDeadlineAt", "2026-12-10T10:05:00Z");
        assertThat(rides.get(1)).containsEntry("mobilePaymentDeadlineAt", null);
    }

    @Test
    void thePendingListMustNotBeEmpty() {
        assertThatThrownBy(() -> DriverException.wavePaymentPending(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @EnumSource(value = DriverErrorCode.class, names = "WAVE_PAYMENT_PENDING", mode = EnumSource.Mode.EXCLUDE)
    void everyOtherRefusalCarriesNoPendingList(DriverErrorCode code) {
        Map<String, Object> body = DriverProblems.body(new DriverException(code, "Refus."), INSTANCE);

        assertThat(body).doesNotContainKey("pendingWaveRides").containsEntry("code", code.name());
    }

    @Test
    void theCodeIsA409() {
        assertThat(DriverErrorCode.WAVE_PAYMENT_PENDING.httpStatus()).isEqualTo(409);
    }
}
