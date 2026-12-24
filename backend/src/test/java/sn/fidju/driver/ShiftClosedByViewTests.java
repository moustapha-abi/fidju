package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sn.fidju.driver.ShiftViews.Shift;
import sn.fidju.driver.ShiftViews.VehicleSummary;

/**
 * {@code Shift.closedByRole} (contrat 3.27.0) : rendu par la vue du service, jamais l'identité du gestionnaire (ADR 0021,
 * minimisation). Sans base.
 */
class ShiftClosedByViewTests {

    private static final Instant T0 = Instant.parse("2026-11-05T06:00:00Z");
    private static final VehicleSummary VEHICLE = new VehicleSummary(UUID.randomUUID(), "ZG-001", null);

    @Test
    void anOpenShiftHasNoClosingRole() {
        ShiftEntity shift = ShiftEntity.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), T0, 100, null);

        assertThat(Shift.of(shift, VEHICLE, null).closedByRole()).isNull();
    }

    @Test
    void aShiftClosedByItsDriverIsMarkedAsDriver() {
        ShiftEntity shift = ShiftEntity.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), T0, 100, null);
        shift.close(T0.plusSeconds(60), 110, null);

        assertThat(Shift.of(shift, VEHICLE, null).closedByRole()).isEqualTo(ShiftClosedBy.DRIVER);
    }

    @Test
    void aShiftClosedByAManagerIsMarkedAsFleetManagerWithoutTheManager() {
        UUID manager = UUID.randomUUID();
        ShiftEntity shift = ShiftEntity.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), T0, 100, null);
        shift.closeByManager(T0.plusSeconds(60), 110, manager);

        Shift view = Shift.of(shift, VEHICLE, null);

        assertThat(view.closedByRole()).isEqualTo(ShiftClosedBy.FLEET_MANAGER);
        assertThat(view.toString()).doesNotContain(manager.toString());
        assertThat(Arrays.stream(Shift.class.getRecordComponents()).map(RecordComponent::getName))
                .contains("closedByRole")
                .doesNotContain("closedByUserId", "closedBy");
    }

    @Test
    void theRoleSurvivesTheAdditionOfTheWaveQrFlag() {
        ShiftEntity shift = ShiftEntity.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), T0, 100, null);
        shift.closeByManager(T0.plusSeconds(60), 110, UUID.randomUUID());

        Shift view = Shift.of(shift, VEHICLE, null).withWaveQrPaymentEnabled(true);

        assertThat(view.closedByRole()).isEqualTo(ShiftClosedBy.FLEET_MANAGER);
        assertThat(view.waveQrPaymentEnabled()).isTrue();
    }
}
