package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * Purge des noms d'utilisateur retenus ({@link PassengerUsernamePurge}), sans base : durée de conservation, limite, et
 * comportement face à un numéro verrouillé. Le comportement sur la vraie base est couvert par {@link
 * PassengerUsernamePurgeIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong> : numéros inventés, de la forme {@code +2217700017xx}.
 */
class PassengerUsernamePurgeTests {

    private static final Instant NOW = Instant.parse("2026-12-16T10:15:30.123456Z");
    private static final String FREE = "+221770001701";
    private static final String BUSY = "+221770001702";

    private NamedParameterJdbcTemplate jdbc;
    private PassengerUsernamePurge purge;

    @BeforeEach
    void purge() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        purge = new PassengerUsernamePurge(
                jdbc,
                transactions,
                new PassengerUsernameRetentionProperties(Duration.ofDays(30)),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void retentionIsThirtyDaysByDefaultAndMustBePositive() {
        assertThat(new PassengerUsernameRetentionProperties(Duration.ofDays(30)).retention())
                .isEqualTo(Duration.ofDays(30));
        for (Duration invalid : new Duration[] {null, Duration.ZERO, Duration.ofDays(-30)}) {
            assertThatThrownBy(() -> new PassengerUsernameRetentionProperties(invalid))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("fidju.account.passenger-usernames.retention");
        }
    }

    /** Limite : l'heure du cœur moins 30 jours exactement, à la précision de l'horloge. */
    @Test
    void theCutoffIsThirtyDaysBeforeNow() {
        assertThat(purge.cutoff(NOW)).isEqualTo(Instant.parse("2026-11-16T10:15:30.123456Z"));
    }

    /** Numéro verrouillé par une connexion en cours : aucune suppression, la ligne est comptée comme laissée. */
    @Test
    void aLockedNumberIsLeftAloneAndAFreeOneIsDeleted() {
        when(jdbc.queryForList(contains("SELECT phone_number"), any(SqlParameterSource.class), eq(String.class)))
                .thenReturn(List.of(BUSY, FREE));
        when(jdbc.queryForObject(contains("pg_try_advisory_xact_lock"), any(SqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(false, true);
        when(jdbc.update(contains("DELETE"), any(SqlParameterSource.class))).thenReturn(1);

        PassengerUsernamePurge.Result result = purge.purge();

        assertThat(result).isEqualTo(new PassengerUsernamePurge.Result(1, 1));
        verify(jdbc, times(1)).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    void nothingExpiredMeansNoLockAndNoDeletion() {
        when(jdbc.queryForList(contains("SELECT phone_number"), any(SqlParameterSource.class), eq(String.class)))
                .thenReturn(List.of());

        assertThat(purge.purge()).isEqualTo(new PassengerUsernamePurge.Result(0, 0));
        verify(jdbc, never()).queryForObject(anyString(), any(SqlParameterSource.class), eq(Boolean.class));
        verify(jdbc, never()).update(anyString(), any(SqlParameterSource.class));
    }
}
