package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

/**
 * Mesures de la passe d'anonymisation (L1-RID-05, issue #322) lues par la supervision, sans base : horloge simulée,
 * données fictives.
 */
class RideAnonymizationMetricsTests {

    private static final Instant NOW = Instant.parse("2027-03-15T10:00:00Z");
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a1");
    private static final String REFUSAL = "ERROR: new row for relation \"rides\" violates check constraint"
            + " \"rides_anonymized_ck\"\n  Detail: Failing row contains (" + RIDE + ", +221700000007, Nom fictif).";

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final Clock clock = mock(Clock.class);
    private final RideAnonymization task;

    RideAnonymizationMetricsTests() {
        when(clock.instant()).thenReturn(NOW);
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        task = new RideAnonymization(
                jdbc,
                transactions,
                new RideAnonymizationProperties(Period.ofMonths(12), 500),
                clock,
                new MockEnvironment(),
                meters);
    }

    /** Un lot d'une course, puis un lot vide. */
    private void oneRideDue() {
        reset(jdbc);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(RIDE), List.of());
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);
    }

    private void updateRefused() {
        oneRideDue();
        when(jdbc.update(anyString(), any(SqlParameterSource.class)))
                .thenThrow(new DataIntegrityViolationException(REFUSAL));
    }

    private double consecutive() {
        return meters.get("fidju.ride.anonymization.failures.consecutive").gauge().value();
    }

    private double lastSuccess() {
        return meters.get("fidju.ride.anonymization.last.success").gauge().value();
    }

    private double anonymized() {
        return meters.get("fidju.ride.anonymization.rides").counter().count();
    }

    @Test
    void beforeAnyPassThereIsNoLastSuccess() {
        assertThat(consecutive()).isZero();
        assertThat(anonymized()).isZero();
        assertThat(lastSuccess()).isNaN();
        assertThat(meters.find("fidju.ride.anonymization.failures").counters()).isEmpty();
    }

    @Test
    void aSuccessfulPassCountsTheRidesAndSetsTheLastSuccess() {
        oneRideDue();

        task.anonymize();

        assertThat(anonymized()).isEqualTo(1);
        assertThat(consecutive()).isZero();
        assertThat(lastSuccess()).isEqualTo(NOW.getEpochSecond());
    }

    @Test
    void aPassWithNothingDueIsASuccessToo() {
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of());

        task.anonymize();

        assertThat(anonymized()).isZero();
        assertThat(lastSuccess()).isEqualTo(NOW.getEpochSecond());
    }

    @Test
    void repeatedFailuresAreCountedByConstraintThenASuccessResetsTheStreak() {
        updateRefused();
        assertThatThrownBy(task::anonymize).isInstanceOf(IllegalStateException.class);
        updateRefused();
        assertThatThrownBy(task::anonymize).isInstanceOf(IllegalStateException.class);

        assertThat(meters.get("fidju.ride.anonymization.failures")
                        .tag("constraint", "rides_anonymized_ck")
                        .counter()
                        .count())
                .isEqualTo(2);
        assertThat(consecutive()).isEqualTo(2);
        assertThat(lastSuccess()).isNaN();
        assertThat(anonymized()).isZero();

        Instant later = NOW.plusSeconds(3600);
        when(clock.instant()).thenReturn(later);
        oneRideDue();
        task.anonymize();

        assertThat(consecutive()).isZero();
        assertThat(lastSuccess()).isEqualTo(later.getEpochSecond());
        assertThat(anonymized()).isEqualTo(1);
        assertThat(meters.get("fidju.ride.anonymization.failures").counter().count()).isEqualTo(2);
    }

    @Test
    void theRidesOfABatchCommittedBeforeAFailureAreCounted() {
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(RIDE));
        when(jdbc.update(anyString(), any(SqlParameterSource.class)))
                .thenReturn(1)
                .thenThrow(new DataIntegrityViolationException(REFUSAL));

        assertThatThrownBy(task::anonymize).isInstanceOf(IllegalStateException.class);

        assertThat(anonymized()).isEqualTo(1);
        assertThat(consecutive()).isEqualTo(1);
    }

    @Test
    void aTransactionThatCannotStartIsAFailedPassAndKeepsItsException() {
        CannotCreateTransactionException refused = new CannotCreateTransactionException("base indisponible");
        when(transactions.getTransaction(any())).thenThrow(refused);

        assertThatThrownBy(task::anonymize).isSameAs(refused);

        assertThat(meters.get("fidju.ride.anonymization.failures").tag("constraint", "inconnue").counter().count())
                .isEqualTo(1);
        assertThat(consecutive()).isEqualTo(1);
    }

    @Test
    void aQuotedNumberIsNeverTakenForAConstraintName() {
        assertThat(RideAnonymization.constraintOf(
                        new RuntimeException("ERROR: violates check constraint \"221770000000\"")))
                .isEqualTo("inconnue");
        assertThat(RideAnonymization.constraintOf(
                        new RuntimeException("ERROR: violates check constraint \"" + "a".repeat(64) + "\"")))
                .isEqualTo("inconnue");
        assertThat(RideAnonymization.constraintOf(
                        new RuntimeException("ERROR: violates check constraint \"rides_anonymized_ck\"")))
                .isEqualTo("rides_anonymized_ck");
    }

    @Test
    void noTagCarriesAnythingButTheConstraintName() {
        updateRefused();
        assertThatThrownBy(task::anonymize).isInstanceOf(IllegalStateException.class);

        assertThat(meters.getMeters().stream()
                        .flatMap(meter -> meter.getId().getTags().stream())
                        .toList())
                .containsExactly(Tag.of("constraint", "rides_anonymized_ck"));
        assertThat(meters.getMeters())
                .allSatisfy(meter -> assertThat(meter.getId().toString())
                        .startsWith("MeterId{name='fidju.ride.anonymization.")
                        .doesNotContain(RIDE.toString())
                        .doesNotContain("+221700000007")
                        .doesNotContain("Nom fictif"));
    }
}
