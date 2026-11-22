package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

/**
 * Conservation des réponses mémorisées du module : propriété {@code fidju.notification.idempotent-responses.retention}
 * et purge.
 */
class PushDeviceIdempotentResponsePurgeTests {

    private static final String PREFIX = "fidju.notification.idempotent-responses";

    @Test
    void theRetentionDefaultsToThirtyDays() {
        assertThat(bind(Map.of()).retention()).isEqualTo(Duration.ofDays(30));
    }

    @Test
    void theRetentionCanBeSetInSpringOrIsoFormat() {
        assertThat(bind(Map.of(PREFIX + ".retention", "30d")).retention()).isEqualTo(Duration.ofDays(30));
        assertThat(bind(Map.of(PREFIX + ".retention", "P30D")).retention()).isEqualTo(Duration.ofDays(30));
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
    }

    @Test
    void thePurgeDeletesFromTheModuleTableBeforeNowMinusTheRetention() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(3);
        Instant now = Instant.parse("2026-11-22T10:00:00Z");
        PushDeviceIdempotentResponsePurge purge =
                new PushDeviceIdempotentResponsePurge(jdbc, bind(Map.of()), Clock.fixed(now, ZoneOffset.UTC));

        assertThat(purge.purge()).isEqualTo(3);

        ArgumentCaptor<SqlParameterSource> parameters = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).update(
                eq("DELETE FROM fidju.notification_idempotent_requests WHERE created_at < :cutoff"),
                parameters.capture());
        assertThat(((MapSqlParameterSource) parameters.getValue()).getValue("cutoff"))
                .isEqualTo(OffsetDateTime.ofInstant(now.minus(Duration.ofDays(30)), ZoneOffset.UTC));
    }

    private static PushDeviceIdempotentResponseProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate(PREFIX, Bindable.of(PushDeviceIdempotentResponseProperties.class));
    }
}
