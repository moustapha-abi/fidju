package sn.fidju.tracking;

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
 * Conservation des positions hors service (ADR 0022), sans base : propriétés, dates limites, requête, tâche planifiée
 * et journal. Le comportement sur la vraie base est couvert par {@link OffDutyPositionPurgeIntegrationTests}.
 */
@ExtendWith(OutputCaptureExtension.class)
class OffDutyPositionPurgeTests {

    private static final String PREFIX = "fidju.tracking.off-duty-positions";
    private static final Instant NOW = Instant.parse("2026-11-22T10:15:30Z");

    @Test
    void theRetentionsDefaultToSevenAndThirtyDays() {
        OffDutyPositionRetentionProperties properties = bind(Map.of());

        assertThat(properties.retention()).isEqualTo(Duration.ofDays(7));
        assertThat(properties.alertRetention()).isEqualTo(Duration.ofDays(30));
    }

    @Test
    void theRetentionsCanBeSetInSpringOrIsoFormat() {
        OffDutyPositionRetentionProperties properties =
                bind(Map.of(PREFIX + ".retention", "P2D", PREFIX + ".alert-retention", "10d"));

        assertThat(properties.retention()).isEqualTo(Duration.ofDays(2));
        assertThat(properties.alertRetention()).isEqualTo(Duration.ofDays(10));
    }

    @Test
    void aZeroOrNegativeRetentionStopsTheCoreWithThePropertyName() {
        for (String property : new String[] {".retention", ".alert-retention"}) {
            for (String value : new String[] {"0s", "-1d"}) {
                assertThatThrownBy(() -> bind(Map.of(PREFIX + property, value)))
                        .as(property + "=" + value)
                        .isInstanceOf(BindException.class)
                        .rootCause()
                        .hasMessageContaining(PREFIX + property);
            }
        }
        assertThatThrownBy(() -> new OffDutyPositionRetentionProperties(null, Duration.ofDays(30)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(PREFIX + ".retention");
    }

    @Test
    void theCutoffsAreNowMinusEachRetention() {
        OffDutyPositionPurge purge = purge(mock(NamedParameterJdbcTemplate.class), bind(Map.of()));

        assertThat(purge.cutoff(NOW)).isEqualTo(Instant.parse("2026-11-15T10:15:30Z"));
        assertThat(purge.alertCutoff(NOW)).isEqualTo(Instant.parse("2026-10-23T10:15:30Z"));
    }

    @Test
    void theQueryDeletesOnlyOffDutyPositionsAndNeverTouchesOnDutyOnes() {
        String sql = OffDutyPositionPurge.DELETE;

        assertThat(sql).contains("p.on_duty = false").contains("p.shift_id IS NULL");
        assertThat(sql).contains("p.recorded_at < :cutoff");
        assertThat(sql).contains("a.type = 'OFF_DUTY_MOVEMENT'").contains("a.resolved_at >= :alertCutoff");
        assertThat(sql).doesNotContain("drop_chunks").doesNotContain("TRUNCATE");
    }

    @Test
    void thePurgeBindsBothCutoffsInUtc() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(4);

        assertThat(purge(jdbc, bind(Map.of())).purge()).isEqualTo(4);

        ArgumentCaptor<SqlParameterSource> parameters = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).update(eq(OffDutyPositionPurge.DELETE), parameters.capture());
        MapSqlParameterSource source = (MapSqlParameterSource) parameters.getValue();
        assertThat(source.getValue("cutoff")).isEqualTo(OffsetDateTime.of(2026, 11, 15, 10, 15, 30, 0, ZoneOffset.UTC));
        assertThat(source.getValue("alertCutoff"))
                .isEqualTo(OffsetDateTime.of(2026, 10, 23, 10, 15, 30, 0, ZoneOffset.UTC));
    }

    @Test
    void thePassIsScheduledOncePerHourWithAFixedDelayAndAnInitialDelayOfOneHour() throws NoSuchMethodException {
        Method task = OffDutyPositionPurge.class.getMethod("purgeOnSchedule");

        Scheduled scheduled = task.getAnnotation(Scheduled.class);

        assertThat(scheduled).isNotNull();
        assertThat(scheduled.timeUnit()).isEqualTo(TimeUnit.HOURS);
        assertThat(scheduled.fixedDelay()).isEqualTo(1);
        assertThat(scheduled.initialDelay()).isEqualTo(1);
        assertThat(scheduled.fixedRate()).isEqualTo(-1);
        assertThat(scheduled.cron()).isEmpty();
    }

    @Test
    void theJournalGivesOnlyTheCountTheCutoffAndTheRetention(CapturedOutput output) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(2);

        purge(jdbc, bind(Map.of())).purgeOnSchedule();

        assertThat(output.getAll())
                .contains("2 position(s) hors service supprimée(s)")
                .contains("2026-11-15T10:15:30Z")
                .contains("PT168H")
                .doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    @Test
    void nothingIsJournaledWhenNothingIsDeleted(CapturedOutput output) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(0);

        assertThat(purge(jdbc, bind(Map.of())).purge()).isZero();

        assertThat(output.getAll()).doesNotContain("position(s) hors service");
    }

    private static OffDutyPositionPurge purge(NamedParameterJdbcTemplate jdbc, OffDutyPositionRetentionProperties props) {
        return new OffDutyPositionPurge(jdbc, props, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static OffDutyPositionRetentionProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate(PREFIX, Bindable.of(OffDutyPositionRetentionProperties.class));
    }
}
