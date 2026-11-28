package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Clock;
import java.time.Instant;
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

/**
 * Conservation des signalements (L1-SAF-02, partie 4 ; arbitrage du 31 octobre 2026) sur la vraie base PostgreSQL et sous
 * le rôle d'exécution {@code fidju_app}, avec une horloge simulée : au passage de minuit, un signalement déposé plus de
 * 12 mois avant est supprimé avec sa description, un signalement plus récent est gardé ; la limite exacte est gardée ; la
 * tâche planifiée purge aussi les signalements ; le journal ne contient ni identifiant ni description.
 *
 * <p><strong>Données de test fictives</strong>. Horloge dans un futur lointain : les autres contextes Spring du même
 * processus partagent la base, et leur purge (horloge réelle) ne doit rien trouver d'échu parmi les lignes d'ici.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class SafetyReportPurgeIntegrationTests {

    /** Passage de minuit : premier instant du jour. */
    private static final Instant MIDNIGHT = Instant.parse("2099-01-01T00:00:00Z");

    /** MIDNIGHT moins 12 mois. */
    private static final Instant CUTOFF = Instant.parse("2098-01-01T00:00:00Z");

    private static final String SECRET_DESCRIPTION = "Description-confidentielle-xyz";

    @Autowired
    private SafetyRatingPurge runningPurge;

    @Autowired
    private SafetyRatingProperties properties;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID ride;
    private ListAppender<ILoggingEvent> logs;
    private Logger purgeLogger;

    @BeforeEach
    void aFinishedRide() {
        jdbc.update("DELETE FROM fidju.ride_reports");
        ride = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " customer_name, customer_language, price_estimate_id, created_at)"
                        + " VALUES (?, 'OPERATEUR', 'TERMINEE', 1, 1,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '+221700000012', 'Client Fictif', 'fr', ?, now())",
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
        jdbc.update("DELETE FROM fidju.ride_reports");
        jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
    }

    @Test
    void aReportFiledMoreThanTwelveMonthsBeforeIsDeletedWithItsDescriptionAndARecentOneIsKept() {
        UUID old = insert("PASSENGER", SECRET_DESCRIPTION, CUTOFF.minusSeconds(1));
        UUID veryOld = insert("DRIVER", "Ancien", Instant.parse("2097-01-01T00:00:00Z"));
        UUID recent = insert("PASSENGER", "Récent", Instant.parse("2098-06-01T00:00:00Z"));
        UUID yesterday = insert("DRIVER", "Hier", MIDNIGHT.minusSeconds(3600));

        assertThat(purgeAt(MIDNIGHT)).isEqualTo(2);

        assertThat(remaining()).containsExactlyInAnyOrder(recent, yesterday).doesNotContain(old, veryOld);
        // La description du signalement supprimé a disparu avec lui.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_reports WHERE description = ?",
                        Integer.class,
                        SECRET_DESCRIPTION))
                .isZero();
        // Rien de plus à supprimer : rejouée, la purge ne change rien.
        assertThat(purgeAt(MIDNIGHT)).isZero();
        assertThat(remaining()).containsExactlyInAnyOrder(recent, yesterday);
    }

    @Test
    void aReportFiledExactlyTwelveMonthsBeforeIsKeptAndOneMicrosecondBeforeIsDeleted() {
        UUID justBefore = insert("PASSENGER", "a", CUTOFF.minusNanos(1_000));
        UUID exactly = insert("PASSENGER", "b", CUTOFF);
        UUID justAfter = insert("PASSENGER", "c", CUTOFF.plusNanos(1_000));

        assertThat(purgeAt(MIDNIGHT)).isEqualTo(1);

        assertThat(remaining()).containsExactlyInAnyOrder(exactly, justAfter).doesNotContain(justBefore);
    }

    @Test
    void theLimitMovesOnlyAtMidnight() {
        UUID lastEvening = insert("PASSENGER", "a", CUTOFF.minusSeconds(3600));

        // 23 h 59 la veille : la limite est celle de la veille, le signalement est gardé.
        assertThat(purgeAt(MIDNIGHT.minusSeconds(60))).isZero();
        assertThat(remaining()).containsExactly(lastEvening);
        // Après minuit, y compris tard dans la journée, la limite du jour s'applique.
        assertThat(purgeAt(MIDNIGHT.plusSeconds(23 * 3600))).isEqualTo(1);
        assertThat(remaining()).isEmpty();
    }

    @Test
    void aLargeBacklogIsDeletedByBatches() {
        int count = SafetyRatingPurge.BATCH_SIZE + 5;
        jdbc.update(
                "INSERT INTO fidju.ride_reports (id, ride_id, reporter_user_id, reporter_role, description, created_at)"
                        + " SELECT gen_random_uuid(), ?, gen_random_uuid(), 'PASSENGER', 'x',"
                        + " ?::timestamptz - make_interval(secs => g) FROM generate_series(1, ?) AS g",
                ride,
                CUTOFF.toString(),
                count);
        UUID kept = insert("PASSENGER", "gardé", CUTOFF);

        assertThat(purgeAt(MIDNIGHT)).isEqualTo(count);

        assertThat(remaining()).containsExactly(kept);
    }

    @Test
    void theLogHoldsOnlyCountsAndTheCutoff() {
        insert("PASSENGER", SECRET_DESCRIPTION, CUTOFF.minusSeconds(1));

        purgeAt(MIDNIGHT);

        List<String> messages =
                logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0))
                .contains("1 signalement(s) de course supprimée(s)")
                .contains(CUTOFF.toString())
                .doesNotContain(SECRET_DESCRIPTION)
                .doesNotContain(ride.toString());
    }

    @Test
    void theScheduledTaskPurgesReportsButKeepsRecentOnes() {
        // La tâche déployée (horloge du cœur) ne touche pas un signalement récent, ni ne supprime les notes récentes.
        UUID recent = insert("PASSENGER", "récent", Instant.parse("2098-12-31T00:00:00Z"));
        UUID future = insert("DRIVER", "futur", Instant.parse("2099-12-31T00:00:00Z"));

        runningPurge.purgeOnSchedule();

        assertThat(remaining()).containsExactlyInAnyOrder(recent, future);
    }

    @Test
    void theScheduledTaskPurgesAReportOlderThanTheRealRetention() {
        // Dépôt en 2001 : bien plus de 12 mois avant l'horloge réelle du cœur.
        UUID ancient = insert("PASSENGER", "très ancien", Instant.parse("2001-01-01T00:00:00Z"));
        UUID recent = insert("PASSENGER", "récent", Instant.parse("2098-12-31T00:00:00Z"));

        runningPurge.purgeOnSchedule();

        assertThat(remaining()).containsExactly(recent).doesNotContain(ancient);
    }

    private int purgeAt(Instant now) {
        return new SafetyRatingPurge(namedJdbc, properties, Clock.fixed(now, ZoneOffset.UTC)).purgeReports();
    }

    private List<UUID> remaining() {
        return jdbc.queryForList("SELECT id FROM fidju.ride_reports WHERE ride_id = ?", UUID.class, ride);
    }

    private UUID insert(String reporterRole, String description, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.ride_reports (id, ride_id, reporter_user_id, reporter_role, description, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?::timestamptz)",
                id,
                ride,
                UUID.randomUUID(),
                reporterRole,
                description,
                createdAt.toString());
        return id;
    }
}
