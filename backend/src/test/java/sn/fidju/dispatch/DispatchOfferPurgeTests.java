package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.Map;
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

/**
 * Conservation des propositions de course (décision du product owner titulaire du 21 novembre 2026, Q3 = A, PR #364),
 * sans base : propriété {@code fidju.dispatch.offers.retention}, date limite, requête et journal. Le comportement sur la
 * vraie base est couvert par {@link DispatchOfferPurgeIntegrationTests}.
 */
@ExtendWith(OutputCaptureExtension.class)
class DispatchOfferPurgeTests {

    private static final String PREFIX = "fidju.dispatch.offers";
    private static final Instant NOW = Instant.parse("2026-11-22T10:15:30Z");

    @Test
    void theRetentionDefaultsToThreeMonths() {
        assertThat(bind(Map.of()).retention()).isEqualTo(Period.ofMonths(3));
    }

    @Test
    void theRetentionCanBeSetInSpringOrIsoFormat() {
        assertThat(bind(Map.of(PREFIX + ".retention", "P6M")).retention()).isEqualTo(Period.ofMonths(6));
        assertThat(bind(Map.of(PREFIX + ".retention", "6m")).retention()).isEqualTo(Period.ofMonths(6));
    }

    @Test
    void aZeroOrNegativeRetentionStopsTheCoreWithThePropertyName() {
        for (String value : new String[] {"P0D", "0d", "-P1M"}) {
            assertThatThrownBy(() -> bind(Map.of(PREFIX + ".retention", value)))
                    .as(value)
                    .isInstanceOf(BindException.class)
                    .rootCause()
                    .hasMessageContaining(PREFIX + ".retention");
        }
        assertThatThrownBy(() -> new DispatchOfferRetentionProperties(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(PREFIX + ".retention");
    }

    @Test
    void theCutoffIsNowMinusTheRetentionInCalendarMonths() {
        DispatchOfferPurge purge = purge(mock(NamedParameterJdbcTemplate.class), bind(Map.of()));

        assertThat(purge.cutoff(NOW)).isEqualTo(Instant.parse("2026-08-22T10:15:30Z"));
        // Mois calendaires : 31 mai moins 3 mois donne le 28 février.
        assertThat(purge.cutoff(Instant.parse("2026-05-31T00:00:00Z"))).isEqualTo(Instant.parse("2026-02-28T00:00:00Z"));
    }

    @Test
    void thePurgeDeletesOnlyClosedOffersClosedStrictlyBeforeTheCutoff() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(4);

        assertThat(purge(jdbc, bind(Map.of())).purge()).isEqualTo(4);

        ArgumentCaptor<SqlParameterSource> parameters = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc)
                .update(
                        eq("DELETE FROM fidju.dispatch_offers WHERE status <> 'PENDING' AND closed_at IS NOT NULL"
                                + " AND closed_at < :cutoff"),
                        parameters.capture());
        assertThat(((MapSqlParameterSource) parameters.getValue()).getValue("cutoff"))
                .isEqualTo(OffsetDateTime.of(2026, 8, 22, 10, 15, 30, 0, ZoneOffset.UTC));
    }

    @Test
    void theJournalGivesOnlyTheCountAndTheCutoff(CapturedOutput output) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(2);

        purge(jdbc, bind(Map.of())).purge();

        assertThat(output.getAll())
                .contains("2 proposition(s) de course close(s) supprimée(s)")
                .contains("2026-08-22T10:15:30Z")
                .doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    @Test
    void nothingIsJournaledWhenNothingIsDeleted(CapturedOutput output) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(0);

        assertThat(purge(jdbc, bind(Map.of())).purge()).isZero();

        assertThat(output.getAll()).doesNotContain("proposition(s) de course");
    }

    private static DispatchOfferPurge purge(NamedParameterJdbcTemplate jdbc, DispatchOfferRetentionProperties props) {
        return new DispatchOfferPurge(jdbc, props, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static DispatchOfferRetentionProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate(PREFIX, Bindable.of(DispatchOfferRetentionProperties.class));
    }
}
