package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Conservation des estimations du prix (ADR 0035, point 3), sans base : propriété
 * {@code fidju.pricing.estimates.retention}, date limite, requête, tâche planifiée et journal. Le comportement sur la
 * vraie base est couvert par {@link PriceEstimatePurgeIntegrationTests}.
 */
@ExtendWith(OutputCaptureExtension.class)
class PriceEstimatePurgeTests {

    private static final String PREFIX = "fidju.pricing.estimates";
    private static final Instant NOW = Instant.parse("2026-11-22T10:15:30Z");

    @Test
    void theRetentionDefaultsToTwentyFourHours() {
        assertThat(bind(Map.of()).retention()).isEqualTo(Duration.ofHours(24));
    }

    @Test
    void theRetentionCanBeSetInSpringOrIsoFormat() {
        assertThat(bind(Map.of(PREFIX + ".retention", "24h")).retention()).isEqualTo(Duration.ofHours(24));
        assertThat(bind(Map.of(PREFIX + ".retention", "PT24H")).retention()).isEqualTo(Duration.ofHours(24));
        assertThat(bind(Map.of(PREFIX + ".retention", "2h")).retention()).isEqualTo(Duration.ofHours(2));
    }

    @Test
    void aZeroOrNegativeRetentionStopsTheCoreWithThePropertyName() {
        for (String value : new String[] {"0s", "-1h"}) {
            assertThatThrownBy(() -> bind(Map.of(PREFIX + ".retention", value)))
                    .as(value)
                    .isInstanceOf(BindException.class)
                    .rootCause()
                    .hasMessageContaining(PREFIX + ".retention");
        }
        assertThatThrownBy(() -> new PriceEstimateRetentionProperties(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(PREFIX + ".retention");
    }

    @Test
    void theCutoffIsNowMinusTheRetention() {
        PriceEstimatePurge purge = purge(mock(NamedParameterJdbcTemplate.class), bind(Map.of()));

        assertThat(purge.cutoff(NOW)).isEqualTo(Instant.parse("2026-11-21T10:15:30Z"));
    }

    @Test
    void thePurgeDeletesOnlyEstimatesExpiredStrictlyBeforeTheCutoff() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(4);

        assertThat(purge(jdbc, bind(Map.of())).purge()).isEqualTo(4);

        ArgumentCaptor<SqlParameterSource> parameters = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc)
                .update(eq("DELETE FROM fidju.price_estimates WHERE expires_at < :cutoff"), parameters.capture());
        assertThat(((MapSqlParameterSource) parameters.getValue()).getValue("cutoff"))
                .isEqualTo(OffsetDateTime.of(2026, 11, 21, 10, 15, 30, 0, ZoneOffset.UTC));
    }

    @Test
    void thePassIsScheduledOncePerHourWithAFixedDelayAndAnInitialDelayOfOneHour() throws NoSuchMethodException {
        Method task = PriceEstimatePurge.class.getMethod("purgeOnSchedule");

        Scheduled scheduled = task.getAnnotation(Scheduled.class);

        assertThat(scheduled).isNotNull();
        assertThat(scheduled.timeUnit()).isEqualTo(TimeUnit.HOURS);
        assertThat(scheduled.fixedDelay()).isEqualTo(1);
        assertThat(scheduled.initialDelay()).isEqualTo(1);
        assertThat(scheduled.fixedRate()).isEqualTo(-1);
        assertThat(scheduled.cron()).isEmpty();
    }

    @Test
    void theScheduledPassUsesTheCoreClock() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);

        purge(jdbc, bind(Map.of())).purgeOnSchedule();

        ArgumentCaptor<SqlParameterSource> parameters = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).update(any(String.class), parameters.capture());
        assertThat(((MapSqlParameterSource) parameters.getValue()).getValue("cutoff"))
                .isEqualTo(NOW.minus(Duration.ofHours(24)).atOffset(ZoneOffset.UTC));
    }

    @Test
    void theJournalGivesOnlyTheCountAndTheCutoff(CapturedOutput output) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(2);

        purge(jdbc, bind(Map.of())).purge();

        assertThat(output.getAll())
                .contains("2 estimation(s) du prix supprimée(s)")
                .contains("2026-11-21T10:15:30Z")
                .doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
                .doesNotContain("+221");
    }

    @Test
    void nothingIsJournaledWhenNothingIsDeleted(CapturedOutput output) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(0);

        assertThat(purge(jdbc, bind(Map.of())).purge()).isZero();

        assertThat(output.getAll()).doesNotContain("estimation(s) du prix");
    }

    private static PriceEstimatePurge purge(NamedParameterJdbcTemplate jdbc, PriceEstimateRetentionProperties props) {
        return new PriceEstimatePurge(jdbc, props, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static PriceEstimateRetentionProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate(PREFIX, Bindable.of(PriceEstimateRetentionProperties.class));
    }
}
