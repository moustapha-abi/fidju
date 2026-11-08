package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

/** Purge commune des réponses mémorisées : contrôles, limite de conservation et journal. */
@ExtendWith(OutputCaptureExtension.class)
class IdempotentResponsePurgeTests {

    private static final Instant NOW = Instant.parse("2026-11-07T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);

    @Test
    void onlyAModuleIdempotencyTableIsAccepted() {
        for (String table : new String[] {
            null, "", "price_estimates", "fidju.driver_idempotent_requests", "x_idempotent_requests; DROP TABLE y",
            "Driver_idempotent_requests"
        }) {
            assertThatThrownBy(() -> new IdempotentResponsePurge(jdbc, table, Duration.ofDays(30), CLOCK))
                    .as(String.valueOf(table))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void theRetentionMustBeStrictlyPositive() {
        for (Duration retention : new Duration[] {null, Duration.ZERO, Duration.ofHours(-1)}) {
            assertThatThrownBy(() -> new IdempotentResponsePurge(jdbc, "driver_idempotent_requests", retention, CLOCK))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> IdempotentResponsePurge.requirePositiveRetention(retention, "fidju.x.retention"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("fidju.x.retention");
        }
        assertThat(IdempotentResponsePurge.requirePositiveRetention(Duration.ofDays(30), "fidju.x.retention"))
                .isEqualTo(Duration.ofDays(30));
    }

    @Test
    void theCutoffIsNowMinusTheRetentionToTheExactInstant() {
        IdempotentResponsePurge thirtyDays =
                new IdempotentResponsePurge(jdbc, "driver_idempotent_requests", Duration.ofDays(30), CLOCK);
        IdempotentResponsePurge oneDay =
                new IdempotentResponsePurge(jdbc, "pricing_idempotent_requests", Duration.ofHours(24), CLOCK);

        assertThat(thirtyDays.cutoff(NOW)).isEqualTo(Instant.parse("2026-10-08T10:00:00Z"));
        assertThat(oneDay.cutoff(NOW)).isEqualTo(Instant.parse("2026-11-06T10:00:00Z"));
    }

    @Test
    void theLogGivesOnlyTheCountTheTableAndTheLimit(CapturedOutput output) {
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(4);
        IdempotentResponsePurge purge =
                new IdempotentResponsePurge(jdbc, "payment_idempotent_requests", Duration.ofDays(30), CLOCK);

        assertThat(purge.purge()).isEqualTo(4);

        assertThat(output)
                .contains("4 réponse(s) mémorisée(s) supprimée(s) de payment_idempotent_requests : création antérieure"
                        + " à 2026-10-08T10:00:00Z (conservation PT720H).");
    }

    @Test
    void nothingIsLoggedWhenNothingIsDeleted(CapturedOutput output) {
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(0);
        IdempotentResponsePurge purge =
                new IdempotentResponsePurge(jdbc, "ride_idempotent_requests", Duration.ofDays(30), CLOCK);

        assertThat(purge.purge()).isZero();

        assertThat(output).doesNotContain("réponse(s) mémorisée(s)");
    }
}
