package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Purge des notes à 12 mois (L1-SAF-02, partie 3), sans base : limite de conservation, lots, journal. Le comportement
 * sur la vraie base est couvert par {@link SafetyRatingPurgeIntegrationTests}.
 */
@ExtendWith(OutputCaptureExtension.class)
class SafetyRatingPurgeTests {

    private static final Instant NOW = Instant.parse("2099-01-01T10:15:30Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);

    private SafetyRatingPurge purge(Period retention) {
        return new SafetyRatingPurge(jdbc, new SafetyRatingProperties(retention), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void theCutoffIsMidnightUtcOfTheDayMinusTheRetention() {
        SafetyRatingPurge purge = purge(Period.ofMonths(12));

        assertThat(purge.cutoff(NOW)).isEqualTo(Instant.parse("2098-01-01T00:00:00Z"));
        // Toute la journée, la même limite : elle n'avance qu'au passage de minuit.
        assertThat(purge.cutoff(Instant.parse("2099-01-01T00:00:00Z")))
                .isEqualTo(Instant.parse("2098-01-01T00:00:00Z"));
        assertThat(purge.cutoff(Instant.parse("2099-01-01T23:59:59.999Z")))
                .isEqualTo(Instant.parse("2098-01-01T00:00:00Z"));
        assertThat(purge.cutoff(Instant.parse("2099-01-02T00:00:00Z")))
                .isEqualTo(Instant.parse("2098-01-02T00:00:00Z"));
    }

    @Test
    void theCutoffUsesCalendarMonthsLikeTheStartupCheck() {
        // 29 février 2096 (bissextile) moins 12 mois : 28 février 2095, comme OffsetDateTime.minus(Period).
        assertThat(purge(Period.ofMonths(12)).cutoff(Instant.parse("2096-02-29T08:00:00Z")))
                .isEqualTo(Instant.parse("2095-02-28T00:00:00Z"));
    }

    @Test
    void theCutoffIsNeverMoreRecentThanNowMinusTheRetention() {
        SafetyRatingPurge purge = purge(Period.ofMonths(12));
        Instant[] instants = {
            Instant.parse("2099-01-01T00:00:00Z"),
            Instant.parse("2099-03-31T23:59:59Z"),
            Instant.parse("2096-02-29T12:00:00Z"),
            Instant.parse("2099-12-31T23:59:59.999Z")
        };
        for (Instant now : instants) {
            Instant noteStillCounted = now.atOffset(ZoneOffset.UTC).minus(Period.ofMonths(12)).toInstant();
            // Une note enregistrée à « maintenant moins 12 mois » est encore dans la fenêtre : elle est gardée.
            assertThat(purge.cutoff(now)).isBeforeOrEqualTo(noteStillCounted);
        }
    }

    @Test
    void theDeletionRunsByBatchesUntilABatchIsNotFull() {
        when(jdbc.update(anyString(), any(SqlParameterSource.class)))
                .thenReturn(SafetyRatingPurge.BATCH_SIZE, SafetyRatingPurge.BATCH_SIZE, 5);

        assertThat(purge(Period.ofMonths(12)).purge()).isEqualTo(2 * SafetyRatingPurge.BATCH_SIZE + 5);

        verify(jdbc, times(3)).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    void anEmptyPurgeRunsOneQueryAndWritesNothingToTheLog(CapturedOutput output) {
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(0);

        assertThat(purge(Period.ofMonths(12)).purge()).isZero();

        verify(jdbc, times(1)).update(anyString(), any(SqlParameterSource.class));
        assertThat(output.getAll()).doesNotContain("note(s) de course");
    }

    @Test
    void theLogGivesCountsAndTheCutoffOnly(CapturedOutput output) {
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(3);

        purge(Period.ofMonths(12)).purge();

        assertThat(output.getAll())
                .contains("3 note(s) de course supprimée(s) en 1 lot(s)")
                .contains("2098-01-01T00:00:00Z");
    }

    @Test
    void theReportsAreDeletedByBatchesFromTheirOwnTableWithTheSameCutoff(CapturedOutput output) {
        when(jdbc.update(contains("fidju.ride_reports"), any(SqlParameterSource.class)))
                .thenReturn(SafetyRatingPurge.BATCH_SIZE, 7);

        assertThat(purge(Period.ofMonths(12)).purgeReports()).isEqualTo(SafetyRatingPurge.BATCH_SIZE + 7);

        verify(jdbc, times(2)).update(contains("fidju.ride_reports"), any(SqlParameterSource.class));
        verify(jdbc, times(0)).update(contains("fidju.ratings"), any(SqlParameterSource.class));
        assertThat(output.getAll())
                .contains("1007 signalement(s) de course supprimée(s) en 2 lot(s)")
                .contains("2098-01-01T00:00:00Z");
    }

    @Test
    void theScheduledPassPurgesRatingsThenReports() {
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(0);

        purge(Period.ofMonths(12)).purgeOnSchedule();

        verify(jdbc, times(1)).update(contains("fidju.ratings"), any(SqlParameterSource.class));
        verify(jdbc, times(1)).update(contains("fidju.ride_reports"), any(SqlParameterSource.class));
    }

    @Test
    void aFailureOfTheRatingsPurgeDoesNotSkipTheReportsPurge() {
        doThrow(new IllegalStateException("base indisponible"))
                .when(jdbc)
                .update(contains("fidju.ratings"), any(SqlParameterSource.class));
        when(jdbc.update(contains("fidju.ride_reports"), any(SqlParameterSource.class)))
                .thenReturn(0);
        SafetyRatingPurge purge = purge(Period.ofMonths(12));

        assertThatThrownBy(purge::purgeOnSchedule).isInstanceOf(IllegalStateException.class);

        verify(jdbc, times(1)).update(contains("fidju.ride_reports"), any(SqlParameterSource.class));
    }

    @Test
    void whenBothPurgesFailTheFirstExceptionIsKeptAndTheSecondIsSuppressed() {
        IllegalStateException ratings = new IllegalStateException("notes");
        IllegalStateException reports = new IllegalStateException("signalements");
        doThrow(ratings).when(jdbc).update(contains("fidju.ratings"), any(SqlParameterSource.class));
        doThrow(reports).when(jdbc).update(contains("fidju.ride_reports"), any(SqlParameterSource.class));
        SafetyRatingPurge purge = purge(Period.ofMonths(12));

        assertThatThrownBy(purge::purgeOnSchedule)
                .isSameAs(ratings)
                .hasSuppressedException(reports);
    }

    @Test
    void aFailureOfTheReportsPurgeAloneIsThrown() {
        IllegalStateException reports = new IllegalStateException("signalements");
        when(jdbc.update(contains("fidju.ratings"), any(SqlParameterSource.class))).thenReturn(0);
        doThrow(reports).when(jdbc).update(contains("fidju.ride_reports"), any(SqlParameterSource.class));

        assertThatThrownBy(() -> purge(Period.ofMonths(12)).purgeOnSchedule()).isSameAs(reports);
    }

    @Test
    void thePassRunsEveryNightAtMidnightInTheBusinessZone() throws NoSuchMethodException {
        Method task = SafetyRatingPurge.class.getMethod("purgeOnSchedule");

        Scheduled scheduled = task.getAnnotation(Scheduled.class);

        assertThat(scheduled).isNotNull();
        assertThat(scheduled.cron()).isEqualTo("0 0 0 * * *");
        assertThat(scheduled.zone()).isEqualTo("${fidju.business-zone}");
        assertThat(scheduled.fixedDelay()).isEqualTo(-1);
        assertThat(scheduled.fixedRate()).isEqualTo(-1);
    }
}
