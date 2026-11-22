package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static sn.fidju.pricing.PricingSchemaIntegrationTests.INITIAL_FARE;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Conservation de {@code price_estimates} (ADR 0035, point 3), sur la vraie base PostgreSQL et sous le rôle
 * d'exécution {@code fidju_app} : une estimation échue depuis plus de 24 heures est supprimée, une estimation échue
 * depuis moins longtemps ou encore valable est gardée, la limite exacte est gardée, une course qui a repris
 * l'estimation n'empêche pas sa suppression (aucune clé étrangère).
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class PriceEstimatePurgeIntegrationTests {

    /**
     * Dans un futur lointain : les contextes Spring des autres classes de test restent vivants dans la même machine
     * virtuelle, sur la même base, avec leur propre purge à l'horloge réelle ; aucune estimation de ce test ne doit
     * leur paraître échue.
     */
    private static final Instant NOW = Instant.parse("2099-01-01T10:00:00Z");

    /** NOW moins 24 heures. */
    private static final Instant CUTOFF = Instant.parse("2098-12-31T10:00:00Z");

    private static final UUID AUTHOR = UUID.randomUUID();

    @Autowired
    private PriceEstimatePurge runningPurge;

    @Autowired
    private PriceEstimateRetentionProperties properties;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyTable() {
        jdbc.update("DELETE FROM fidju.price_estimates");
    }

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM fidju.price_estimates");
    }

    @Test
    void theDefaultRetentionIsTwentyFourHoursAndTheTaskRunsUnderTheAppRole() {
        assertThat(properties.retention()).isEqualTo(Duration.ofHours(24));
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        assertThat(runningPurge.cutoff(NOW)).isEqualTo(CUTOFF);
    }

    @Test
    void estimatesExpiredForMoreThanTwentyFourHoursAreDeletedAndTheOthersKept() {
        UUID expiredLongAgo = insert(CUTOFF.minusSeconds(1), "+221771234567");
        UUID expiredVeryLongAgo = insert(Instant.parse("2098-01-01T00:00:00Z"), null);
        UUID expiredAtTheLimit = insert(CUTOFF, null);
        UUID expiredRecently = insert(NOW.minus(Duration.ofHours(2)), "+221771234567");
        UUID stillValid = insert(NOW.plusSeconds(600), null);

        assertThat(purgeAt(NOW)).isEqualTo(2);

        assertThat(remaining())
                .containsExactlyInAnyOrder(expiredAtTheLimit, expiredRecently, stillValid)
                .doesNotContain(expiredLongAgo, expiredVeryLongAgo);
        // Rien de plus à supprimer : la purge rejouée ne change rien.
        assertThat(purgeAt(NOW)).isZero();
        assertThat(remaining()).hasSize(3);
    }

    @Test
    void anEstimateExpiredOneMicrosecondBeforeTheLimitIsDeletedAndOneAtTheLimitIsKept() {
        UUID justBefore = insert(CUTOFF.minusNanos(1_000), null);
        UUID exactly = insert(CUTOFF, null);
        UUID justAfter = insert(CUTOFF.plusNanos(1_000), null);

        assertThat(purgeAt(NOW)).isEqualTo(1);

        assertThat(remaining()).containsExactlyInAnyOrder(exactly, justAfter).doesNotContain(justBefore);
    }

    @Test
    void aStillValidEstimateIsNeverDeletedWhateverTheClockOfTheTest() {
        UUID valid = insert(NOW.plusSeconds(1), null);

        assertThat(purgeAt(NOW)).isZero();
        // À l'échéance, puis 24 heures moins une seconde après : toujours gardée.
        assertThat(purgeAt(NOW.plusSeconds(1))).isZero();
        assertThat(purgeAt(NOW.plusSeconds(1).plus(Duration.ofHours(24)).minusSeconds(1))).isZero();
        assertThat(remaining()).containsExactly(valid);
        // 24 heures et une seconde après l'échéance : supprimée.
        assertThat(purgeAt(NOW.plusSeconds(1).plus(Duration.ofHours(24)).plusSeconds(1))).isEqualTo(1);
        assertThat(remaining()).isEmpty();
    }

    @Test
    void theSimulatedClockDecidesNotTheSystemClock() {
        UUID id = insert(NOW, null);

        assertThat(purgeAt(NOW.plus(Duration.ofHours(24)))).isZero();
        assertThat(remaining()).containsExactly(id);
        assertThat(purgeAt(NOW.plus(Duration.ofHours(24)).plusSeconds(1))).isEqualTo(1);
    }

    @Test
    void anEstimateStillReferencedByARideIdIsDeletedAsThereIsNoForeignKey() {
        UUID id = insert(CUTOFF.minusSeconds(1), "+221771234567");

        // Aucune contrainte ne pointe vers price_estimates (V11 : la course garde seulement l'identifiant).
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pg_constraint WHERE contype = 'f' AND confrelid = 'fidju.price_estimates'::regclass",
                        Integer.class))
                .isZero();
        assertThat(purgeAt(NOW)).isEqualTo(1);
        assertThat(remaining()).doesNotContain(id);
    }

    @Test
    void theScheduledTaskKeepsRecentAndValidEstimates() {
        // La tâche déployée (horloge du cœur, 2026 ou plus) ne touche ni une estimation valable ni une estimation
        // échue depuis moins de 24 heures par rapport à l'horloge réelle.
        UUID valid = insert(Instant.now().plus(Duration.ofHours(1)), null);
        UUID recentlyExpired = insert(Instant.now().minus(Duration.ofHours(1)), null);

        runningPurge.purgeOnSchedule();

        assertThat(remaining()).containsExactlyInAnyOrder(valid, recentlyExpired);
    }

    private int purgeAt(Instant now) {
        return new PriceEstimatePurge(namedJdbc, properties, Clock.fixed(now, ZoneOffset.UTC)).purge();
    }

    private List<UUID> remaining() {
        return jdbc.queryForList("SELECT id FROM fidju.price_estimates WHERE created_by_user_id = ?", UUID.class, AUTHOR);
    }

    /** Estimation de 500 XOF sur le tarif initial, créée une heure avant son échéance ; téléphone d'opérateur ou rien. */
    private UUID insert(Instant expiresAt, String phone) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.price_estimates (id, fare_id, price_xof, discount_xof, amount_due_xof, pickup,"
                        + " dropoff, created_by_user_id, created_by_role, customer_phone, created_at, expires_at)"
                        + " VALUES (?, ?, 500, 0, 500, ST_SetSRID(ST_MakePoint(0.25, 0.5), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.125, 0.75), 4326)::geography, ?, ?, ?, ?, ?)",
                id,
                INITIAL_FARE,
                AUTHOR,
                phone == null ? "PASSENGER" : "OPERATOR",
                phone,
                Timestamp.from(expiresAt.minusSeconds(3600)),
                Timestamp.from(expiresAt));
        return id;
    }
}
