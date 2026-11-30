package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.Period;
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
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Conservation des points bruts en service (ADR 0022), sans base : propriété, limite, requête, lots, tâche planifiée et
 * journal. Le comportement sur la vraie base est couvert par {@link InServicePositionPurgeIntegrationTests}.
 */
@ExtendWith(OutputCaptureExtension.class)
class InServicePositionPurgeTests {

    private static final String PREFIX = "fidju.tracking.in-service-positions";
    private static final Instant NOW = Instant.parse("2026-11-28T10:15:30Z");

    @Test
    void theRetentionDefaultsToThreeMonthsAndTheBatchTo5000() {
        InServicePositionRetentionProperties properties = bind(Map.of());

        assertThat(properties.retention()).isEqualTo(Period.ofMonths(3));
        assertThat(properties.batchSize()).isEqualTo(5000);
    }

    @Test
    void theRetentionCanBeSetInIsoOrSpringFormat() {
        assertThat(bind(Map.of(PREFIX + ".retention", "P2M")).retention()).isEqualTo(Period.ofMonths(2));
        assertThat(bind(Map.of(PREFIX + ".retention", "3m")).retention()).isEqualTo(Period.ofMonths(3));
        assertThat(bind(Map.of(PREFIX + ".batch-size", "10")).batchSize()).isEqualTo(10);
    }

    @Test
    void aZeroOrNegativeRetentionStopsTheCoreWithThePropertyName() {
        for (String value : new String[] {"P0D", "0m", "-P3M", "-1m", "P-1D"}) {
            assertThatThrownBy(() -> bind(Map.of(PREFIX + ".retention", value)))
                    .as("retention=" + value)
                    .isInstanceOf(BindException.class)
                    .rootCause()
                    .hasMessageContaining(PREFIX + ".retention");
        }
        assertThatThrownBy(() -> new InServicePositionRetentionProperties(null, 10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(PREFIX + ".retention");
    }

    @Test
    void theCoreRefusesToStartWithAnInvalidRetention() {
        for (String value : new String[] {"0m", "-3m"}) {
            new ApplicationContextRunner()
                    .withUserConfiguration(InServicePositionPurge.class)
                    .withBean(NamedParameterJdbcTemplate.class, () -> mock(NamedParameterJdbcTemplate.class))
                    .withBean(Clock.class, () -> Clock.fixed(NOW, ZoneOffset.UTC))
                    .withPropertyValues(PREFIX + ".retention=" + value)
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(context.getStartupFailure()).rootCause().hasMessageContaining(PREFIX + ".retention");
                    });
        }
    }

    @Test
    void aRetentionOfThreeMonthsOrLessIsAcceptedAndALongerOneIsRefused() {
        for (String value : new String[] {"P3M", "P2M", "P10D"}) {
            assertThat(bind(Map.of(PREFIX + ".retention", value)).retention()).as(value).isEqualTo(Period.parse(value));
        }
        for (String value : new String[] {"P3M1D", "P4M", "P1Y", "P12M", "P2M31D", "P100D", "1y"}) {
            assertThatThrownBy(() -> bind(Map.of(PREFIX + ".retention", value)))
                    .as("retention=" + value)
                    .isInstanceOf(BindException.class)
                    .rootCause()
                    .hasMessageContaining(PREFIX + ".retention")
                    .hasMessageContaining("confidentialité");
        }
    }

    @Test
    void theCoreRefusesToStartWithARetentionAboveThreeMonths() {
        for (String value : new String[] {"P3M1D", "P4M", "P1Y"}) {
            new ApplicationContextRunner()
                    .withUserConfiguration(InServicePositionPurge.class)
                    .withBean(NamedParameterJdbcTemplate.class, () -> mock(NamedParameterJdbcTemplate.class))
                    .withBean(Clock.class, () -> Clock.fixed(NOW, ZoneOffset.UTC))
                    .withPropertyValues(PREFIX + ".retention=" + value)
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(context.getStartupFailure()).rootCause().hasMessageContaining(PREFIX + ".retention");
                    });
        }
    }

    @Test
    void theCoreStartsWithTheDefaultRetention() {
        new ApplicationContextRunner()
                .withUserConfiguration(InServicePositionPurge.class)
                .withBean(NamedParameterJdbcTemplate.class, () -> mock(NamedParameterJdbcTemplate.class))
                .withBean(Clock.class, () -> Clock.fixed(NOW, ZoneOffset.UTC))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .getBean(InServicePositionRetentionProperties.class)
                        .extracting(InServicePositionRetentionProperties::retention)
                        .isEqualTo(Period.ofMonths(3)));
    }

    @Test
    void aBatchSizeBelowOneStopsTheCoreWithThePropertyName() {
        for (String value : new String[] {"0", "-5"}) {
            assertThatThrownBy(() -> bind(Map.of(PREFIX + ".batch-size", value)))
                    .as("batch-size=" + value)
                    .isInstanceOf(BindException.class)
                    .rootCause()
                    .hasMessageContaining(PREFIX + ".batch-size");
        }
    }

    @Test
    void theCutoffIsNowMinusThreeCalendarMonthsInUtc() {
        InServicePositionPurge purge = purge(mock(NamedParameterJdbcTemplate.class), bind(Map.of()));

        assertThat(purge.cutoff(NOW)).isEqualTo(Instant.parse("2026-08-28T10:15:30Z"));
        // Mois calendaires, pas 90 jours : 31 mai moins 3 mois = 28 février.
        assertThat(purge.cutoff(Instant.parse("2027-05-31T00:00:00Z"))).isEqualTo(Instant.parse("2027-02-28T00:00:00Z"));
        // Le jour change à minuit UTC, pas à minuit de Dakar.
        assertThat(purge.cutoff(Instant.parse("2026-11-28T00:00:00Z"))).isEqualTo(Instant.parse("2026-08-28T00:00:00Z"));
    }

    @Test
    void theQueryDeletesOnlyOnDutyPositionsInABoundedBatch() {
        String sql = InServicePositionPurge.DELETE_BATCH;

        assertThat(sql).contains("p.on_duty = true").contains("p.recorded_at < :cutoff").contains("LIMIT :batch");
        assertThat(sql).doesNotContain("on_duty = false").doesNotContain("shift_id IS NULL");
        assertThat(sql).doesNotContain("drop_chunks").doesNotContain("TRUNCATE");
    }

    @Test
    void thePurgeBindsTheCutoffInUtcAndTheBatchSize() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(4);

        assertThat(purge(jdbc, bind(Map.of())).purge()).isEqualTo(4);

        ArgumentCaptor<SqlParameterSource> parameters = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).update(eq(InServicePositionPurge.DELETE_BATCH), parameters.capture());
        MapSqlParameterSource source = (MapSqlParameterSource) parameters.getValue();
        assertThat(source.getValue("cutoff")).isEqualTo(OffsetDateTime.of(2026, 8, 28, 10, 15, 30, 0, ZoneOffset.UTC));
        assertThat(source.getValue("batch")).isEqualTo(5000);
    }

    @Test
    void thePurgeLoopsWhileBatchesAreFullAndStopsAtTheFirstIncompleteOne() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(10, 10, 3);

        assertThat(purge(jdbc, bind(Map.of(PREFIX + ".batch-size", "10"))).purge()).isEqualTo(23);

        verify(jdbc, times(3)).update(any(String.class), any(SqlParameterSource.class));
    }

    @Test
    void anExactMultipleOfTheBatchSizeCostsOneMoreEmptyQuery() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(10, 0);

        assertThat(purge(jdbc, bind(Map.of(PREFIX + ".batch-size", "10"))).purge()).isEqualTo(10);

        verify(jdbc, times(2)).update(any(String.class), any(SqlParameterSource.class));
    }

    @Test
    void thePassIsScheduledOncePerHourWithAFixedDelayAndAnInitialDelayOfOneHour() throws NoSuchMethodException {
        Method task = InServicePositionPurge.class.getMethod("purgeOnSchedule");

        Scheduled scheduled = task.getAnnotation(Scheduled.class);

        assertThat(scheduled).isNotNull();
        assertThat(scheduled.timeUnit()).isEqualTo(TimeUnit.HOURS);
        assertThat(scheduled.fixedDelay()).isEqualTo(1);
        assertThat(scheduled.initialDelay()).isEqualTo(1);
        assertThat(scheduled.fixedRate()).isEqualTo(-1);
        assertThat(scheduled.cron()).isEmpty();
    }

    @Test
    void theJournalGivesOnlyNumbersTheCutoffAndTheRetention(CapturedOutput output) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(2);

        purge(jdbc, bind(Map.of())).purgeOnSchedule();

        assertThat(output.getAll())
                .contains("2 position(s) en service supprimée(s) en 1 lot(s)")
                .contains("2026-08-28T10:15:30Z")
                .contains("P3M")
                .containsPattern("durée \\d+ ms")
                .doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
                .doesNotContainIgnoringCase("POINT(");
    }

    @Test
    void nothingIsJournaledWhenNothingIsDeleted(CapturedOutput output) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(0);

        assertThat(purge(jdbc, bind(Map.of())).purge()).isZero();

        assertThat(output.getAll()).doesNotContain("position(s) en service");
    }

    @Test
    void aFailedPassIsJournaledWithoutTheDatabaseMessageAndTheNextScheduledPassRuns(CapturedOutput output) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class)))
                .thenReturn(10)
                .thenThrow(new DataIntegrityViolationException(
                        "Key (vehicle_id)=(0190d0a0-0000-7000-8000-0000000007a1) POINT(0.25 0.5)"))
                .thenReturn(7);
        InServicePositionPurge purge = purge(jdbc, bind(Map.of(PREFIX + ".batch-size", "10")));

        assertThatThrownBy(purge::purge)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("0190d0a0")
                .hasNoCause();
        // La tâche planifiée ne laisse pas l'échec remonter : la passe suivante, elle, aboutit.
        purge.purgeOnSchedule();

        assertThat(output.getAll())
                .contains("Purge des positions en service interrompue après 10 ligne(s) en 1 lot(s)")
                .contains("DataIntegrityViolationException")
                .contains("7 position(s) en service supprimée(s)")
                .doesNotContain("0190d0a0")
                .doesNotContainIgnoringCase("POINT(");
    }

    @Test
    void aFailureInTheScheduledTaskNeverEscapesIt(CapturedOutput output) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class)))
                .thenThrow(new DataIntegrityViolationException("détail de la base"));

        purge(jdbc, bind(Map.of())).purgeOnSchedule();

        assertThat(output.getAll()).contains("reprise à la prochaine passe").doesNotContain("détail de la base");
    }

    private static InServicePositionPurge purge(
            NamedParameterJdbcTemplate jdbc, InServicePositionRetentionProperties properties) {
        return new InServicePositionPurge(jdbc, properties, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static InServicePositionRetentionProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate(PREFIX, Bindable.of(InServicePositionRetentionProperties.class));
    }
}
