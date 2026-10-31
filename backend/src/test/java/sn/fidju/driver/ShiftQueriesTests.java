package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** API publique {@link ShiftQueries} : période d'un service ouvert puis fermé ; sans base. */
class ShiftQueriesTests {

    private static final Instant START = Instant.parse("2026-10-30T07:00:00Z");
    private static final Instant END = Instant.parse("2026-10-30T15:00:00Z");

    @Test
    void theOpenShiftPeriodHasNoEnd() {
        UUID id = UUID.randomUUID();
        UUID driver = UUID.randomUUID();
        UUID vehicle = UUID.randomUUID();
        ShiftEntity shift = ShiftEntity.of(id, driver, vehicle, START, 100, null);

        ShiftPeriod period = DriverShiftQueries.period(shift);

        assertThat(period).isEqualTo(new ShiftPeriod(id, driver, vehicle, START, null));
        assertThat(period.isOpen()).isTrue();
        assertThat(period.covers(START)).isTrue();
        assertThat(period.covers(START.minusMillis(1))).isFalse();
        assertThat(period.covers(END.plusSeconds(86_400))).isTrue();
    }

    @Test
    void theClosedShiftPeriodEndsAtTheServerClosingTime() {
        ShiftEntity shift = ShiftEntity.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), START, 100, null);
        shift.close(END, 120, END.minusSeconds(600));

        ShiftPeriod period = DriverShiftQueries.period(shift);

        assertThat(period.isOpen()).isFalse();
        assertThat(period.endedAt()).isEqualTo(END);
        assertThat(period.covers(END)).isTrue();
        assertThat(period.covers(END.plusMillis(1))).isFalse();
    }

    @Test
    void aPeriodRequiresItsIdentifiersAndStart() {
        assertThatThrownBy(() -> new ShiftPeriod(null, UUID.randomUUID(), UUID.randomUUID(), START, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ShiftPeriod(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, null))
                .isInstanceOf(NullPointerException.class);
    }
}
