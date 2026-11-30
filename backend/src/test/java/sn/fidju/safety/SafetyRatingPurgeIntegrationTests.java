package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.driver.DriverRatingPolicy;
import sn.fidju.driver.DriverRatingProvider;
import sn.fidju.driver.DriverRatingProvider.RatingTotals;

/**
 * Conservation des notes (L1-SAF-02, partie 3 ; politique de confidentialité publiée, PR #92) sur la vraie base
 * PostgreSQL et sous le rôle d'exécution {@code fidju_app}, avec une horloge simulée : au passage de minuit, une note
 * enregistrée plus de 12 mois avant est supprimée avec son commentaire ; une note enregistrée moins de 12 mois avant
 * est gardée et reste comptée dans la moyenne (chemin réel {@link DriverRatingProvider}, fenêtre de
 * {@link DriverRatingPolicy}) ; la limite exacte est gardée ; le journal ne contient ni identifiant ni commentaire.
 *
 * <p>La purge des signalements est testée dans {@link SafetyReportPurgeIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong>. Horloge dans un futur lointain : les autres contextes Spring du même
 * processus partagent la base, et leur purge (horloge réelle) ne doit rien trouver d'échu parmi les lignes d'ici.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class SafetyRatingPurgeIntegrationTests {

    /** Passage de minuit : premier instant du jour. */
    private static final Instant MIDNIGHT = Instant.parse("2099-01-01T00:00:00Z");

    /** MIDNIGHT moins 12 mois. */
    private static final Instant CUTOFF = Instant.parse("2098-01-01T00:00:00Z");

    private static final String SECRET_COMMENT = "Commentaire-confidentiel-xyz";

    @Autowired
    private SafetyRatingPurge runningPurge;

    @Autowired
    private SafetyRatingProperties properties;

    @Autowired
    private DriverRatingProvider provider;

    @Autowired
    private DriverRatingPolicy policy;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID ride;
    private UUID driver;
    private ListAppender<ILoggingEvent> logs;
    private Logger purgeLogger;

    @BeforeEach
    void aFinishedRide() {
        jdbc.update("DELETE FROM fidju.ratings");
        ride = UUID.randomUUID();
        driver = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " customer_name, customer_language, price_estimate_id, created_at)"
                        + " VALUES (?, 'OPERATEUR', 'TERMINEE', 1, 1,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '+221700000011', 'Client Fictif', 'fr', ?, now())",
                ride,
                fare,
                UUID.randomUUID());
        purgeLogger = (Logger) LoggerFactory.getLogger(SafetyRatingPurge.class);
        logs = new ListAppender<>();
        logs.start();
        purgeLogger.addAppender(logs);
        purgeLogger.setLevel(Level.INFO);
    }

    @AfterEach
    void leaveNothing() {
        purgeLogger.detachAppender(logs);
        jdbc.update("DELETE FROM fidju.ratings");
        jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
    }

    @Test
    void theRetentionIsTwelveMonthsAndTheTaskRunsUnderTheAppRole() {
        assertThat(properties.retention()).isEqualTo(Period.ofMonths(12));
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        assertThat(runningPurge.cutoff(MIDNIGHT)).isEqualTo(CUTOFF);
    }

    @Test
    void aRatingOlderThanTwelveMonthsIsDeletedWithItsCommentAndARecentOneIsKeptAndStillCounted() {
        UUID old = insert(driver, "PASSENGER", 1, SECRET_COMMENT, CUTOFF.minusSeconds(1));
        UUID veryOld = insert(driver, "PASSENGER", 2, null, Instant.parse("2097-01-01T00:00:00Z"));
        UUID recent = insert(driver, "PASSENGER", 5, "Très bien", Instant.parse("2098-06-01T00:00:00Z"));
        UUID yesterday = insert(driver, "PASSENGER", 4, null, MIDNIGHT.minusSeconds(3600));

        assertThat(purgeAt(MIDNIGHT)).isEqualTo(2);

        assertThat(remaining()).containsExactlyInAnyOrder(recent, yesterday).doesNotContain(old, veryOld);
        // Le commentaire de la note supprimée a disparu avec elle.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ratings WHERE comment = ?", Integer.class, SECRET_COMMENT))
                .isZero();
        // Les notes gardées sont celles que la moyenne compte, par le chemin réel de la note du chauffeur.
        assertThat(totalsAt(MIDNIGHT)).isEqualTo(new RatingTotals(2, 9));
        // Rien de plus à supprimer : rejouée, la purge ne change rien.
        assertThat(purgeAt(MIDNIGHT)).isZero();
        assertThat(totalsAt(MIDNIGHT)).isEqualTo(new RatingTotals(2, 9));
    }

    @Test
    void purgingNeverChangesTheTotalsOfTheWindowAtTheSameInstant() {
        insert(driver, "PASSENGER", 3, null, CUTOFF.minusSeconds(1));
        insert(driver, "PASSENGER", 4, null, CUTOFF);
        insert(driver, "PASSENGER", 5, null, CUTOFF.plusSeconds(1));
        // Lecture à minuit pile, avant la purge : la fenêtre de 12 mois commence exactement à la limite.
        RatingTotals before = totalsAt(MIDNIGHT);

        purgeAt(MIDNIGHT);

        assertThat(before).isEqualTo(new RatingTotals(2, 9));
        assertThat(totalsAt(MIDNIGHT)).isEqualTo(before);
    }

    @Test
    void aRatingRecordedExactlyTwelveMonthsBeforeIsKeptAndOneMicrosecondBeforeIsDeleted() {
        UUID justBefore = insert(driver, "PASSENGER", 1, null, CUTOFF.minusNanos(1_000));
        UUID exactly = insert(driver, "PASSENGER", 2, null, CUTOFF);
        UUID justAfter = insert(driver, "PASSENGER", 3, null, CUTOFF.plusNanos(1_000));

        assertThat(purgeAt(MIDNIGHT)).isEqualTo(1);

        assertThat(remaining()).containsExactlyInAnyOrder(exactly, justAfter).doesNotContain(justBefore);
    }

    @Test
    void theLimitMovesOnlyAtMidnight() {
        UUID lastEvening = insert(driver, "PASSENGER", 4, null, CUTOFF.minusSeconds(3600));

        // 23 h 59 la veille : la limite est celle de la veille, la note est gardée.
        assertThat(purgeAt(MIDNIGHT.minusSeconds(60))).isZero();
        assertThat(remaining()).containsExactly(lastEvening);
        // Après minuit, y compris tard dans la journée, la limite du jour s'applique.
        assertThat(purgeAt(MIDNIGHT.plusSeconds(23 * 3600))).isEqualTo(1);
        assertThat(remaining()).isEmpty();
    }

    @Test
    void ratingsGivenByDriversFollowTheSameRetention() {
        UUID old = insert(UUID.randomUUID(), "DRIVER", 1, SECRET_COMMENT, CUTOFF.minusSeconds(1));
        UUID recent = insert(UUID.randomUUID(), "DRIVER", 2, null, CUTOFF.plusSeconds(1));

        assertThat(purgeAt(MIDNIGHT)).isEqualTo(1);

        assertThat(remaining()).containsExactly(recent).doesNotContain(old);
    }

    @Test
    void aLargeBacklogIsDeletedByBatches() {
        int count = SafetyRatingPurge.BATCH_SIZE + 5;
        jdbc.update(
                "INSERT INTO fidju.ratings (id, ride_id, rater_user_id, rater_role, target_user_id, score, created_at)"
                        + " SELECT gen_random_uuid(), ?, gen_random_uuid(), 'PASSENGER', ?, 3,"
                        + " ?::timestamptz - make_interval(secs => g) FROM generate_series(1, ?) AS g",
                ride,
                driver,
                CUTOFF.toString(),
                count);
        UUID kept = insert(driver, "PASSENGER", 5, null, CUTOFF);

        assertThat(purgeAt(MIDNIGHT)).isEqualTo(count);

        assertThat(remaining()).containsExactly(kept);
    }

    @Test
    void theLogHoldsOnlyCountsAndTheCutoff() {
        insert(driver, "PASSENGER", 1, SECRET_COMMENT, CUTOFF.minusSeconds(1));

        purgeAt(MIDNIGHT);

        List<String> messages =
                logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0))
                .contains("1 note(s) de course supprimée(s)")
                .contains(CUTOFF.toString())
                .doesNotContain(SECRET_COMMENT)
                .doesNotContain(driver.toString())
                .doesNotContain(ride.toString());
    }

    @Test
    void theScheduledTaskKeepsRecentRatings() {
        // La tâche déployée (horloge du cœur) ne touche pas une note récente.
        UUID recent = insert(driver, "PASSENGER", 4, null, Instant.parse("2098-12-31T00:00:00Z"));

        runningPurge.purgeOnSchedule();

        assertThat(remaining()).containsExactly(recent);
    }

    private int purgeAt(Instant now) {
        return new SafetyRatingPurge(namedJdbc, properties, Clock.fixed(now, ZoneOffset.UTC)).purge();
    }

    /** Nombre et somme des notes reçues, fenêtre et lecture à l'instant donné, comme le module Chauffeurs. */
    private RatingTotals totalsAt(Instant now) {
        Instant from = now.atOffset(ZoneOffset.UTC).minus(policy.window()).toInstant();
        return provider.totals(driver, from, now.plusMillis(1));
    }

    private List<UUID> remaining() {
        return jdbc.queryForList("SELECT id FROM fidju.ratings WHERE ride_id = ?", UUID.class, ride);
    }

    private UUID insert(UUID target, String raterRole, int score, String comment, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.ratings (id, ride_id, rater_user_id, rater_role, target_user_id, score, comment,"
                        + " created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?::timestamptz)",
                id,
                ride,
                UUID.randomUUID(),
                raterRole,
                target,
                score,
                comment,
                createdAt.toString());
        return id;
    }
}
