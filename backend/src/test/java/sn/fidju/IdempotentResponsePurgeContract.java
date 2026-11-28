package sn.fidju;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import sn.fidju.shared.IdempotentResponsePurge;

/**
 * Contrat commun des purges de réponses mémorisées (ADR 0047, point 6 ; ADR 0048, point 6), joué pour chaque table
 * {@code <module>_idempotent_requests} par une sous-classe du module, sur la vraie base PostgreSQL (Testcontainers)
 * et sous le rôle d'exécution {@code fidju_app} : durée par défaut du cœur démarré, purge à heure fixe (ligne plus
 * ancienne que la durée supprimée, ligne créée exactement à la limite et lignes plus récentes gardées), journal limité
 * au nombre de lignes, droit {@code DELETE} de {@code fidju_app}.
 *
 * <p>L'horloge de la purge est fixée en 2001 : les lignes des autres tests, créées à l'heure réelle, sont toutes plus
 * récentes que la limite et ne sont jamais touchées. Les lignes du test sont supprimées après chaque test.
 *
 * <p><strong>Données de test fictives</strong> : la réponse mémorisée est un texte inventé, qui ne désigne personne.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
public abstract class IdempotentResponsePurgeContract {

    /** Heure fixe de la purge. */
    protected static final Instant NOW = Instant.parse("2001-03-01T10:00:00Z");

    /** Contenu reconnaissable d'une réponse mémorisée : il ne doit jamais apparaître dans les journaux. */
    private static final String STORED_BODY = "{\"note\":\"contenu-fictif-de-reponse-memorisee\"}";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    private final List<UUID> inserted = new ArrayList<>();

    /** Table du module, sans schéma. */
    protected abstract String table();

    /** Durée par défaut attendue (décision). */
    protected abstract Duration expectedDefaultRetention();

    /** Purge configurée par le cœur démarré (bean du module). */
    protected abstract IdempotentResponsePurge runningPurge();

    /** Purge du module construite avec la configuration du cœur, mais l'horloge donnée. */
    protected abstract int purgeAt(Clock clock);

    @AfterEach
    void removeTestLines() {
        if (!inserted.isEmpty()) {
            namedJdbc.update(
                    "DELETE FROM fidju." + table() + " WHERE id IN (:ids)", new MapSqlParameterSource("ids", inserted));
            inserted.clear();
        }
    }

    @Test
    void theRunningCoreUsesTheDecidedRetentionOnItsOwnTable() {
        IdempotentResponsePurge purge = runningPurge();
        assertThat(purge.table()).isEqualTo(table());
        assertThat(purge.retention()).isEqualTo(expectedDefaultRetention());
        assertThat(purge.cutoff(NOW)).isEqualTo(NOW.minus(expectedDefaultRetention()));
    }

    @Test
    void linesOlderThanTheRetentionArePurgedByTheAppRoleAndTheLimitIsKept(CapturedOutput output) {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        Instant cutoff = NOW.minus(expectedDefaultRetention());
        UUID older = insertAt(cutoff.minusMillis(1));
        UUID muchOlder = insertAt(cutoff.minus(Duration.ofDays(400)));
        UUID atTheLimit = insertAt(cutoff);
        UUID justAfter = insertAt(cutoff.plusMillis(1));
        UUID recent = insertAt(NOW);

        assertThat(purgeAt(Clock.fixed(NOW, ZoneOffset.UTC))).isEqualTo(2);

        assertThat(remaining()).containsExactlyInAnyOrder(atTheLimit, justAfter, recent);
        assertThat(remaining()).doesNotContain(older, muchOlder);
        // Rien de plus à supprimer : la purge rejouée ne change rien.
        assertThat(purgeAt(Clock.fixed(NOW, ZoneOffset.UTC))).isZero();
        // Le journal donne le nombre et la table, jamais le contenu d'une réponse.
        assertThat(output)
                .contains("2 réponse(s) mémorisée(s) supprimée(s) de " + table())
                .doesNotContain("contenu-fictif-de-reponse-memorisee");
    }

    @Test
    void theAppRoleMayDeleteFromTheTable() {
        assertThat(jdbc.queryForObject(
                        "SELECT has_table_privilege('fidju." + table() + "', 'DELETE')", Boolean.class))
                .isTrue();
    }

    private UUID insertAt(Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju." + table() + " (id, caller_id, idempotency_key, operation, request_hash,"
                        + " response_status, response_body, created_at) VALUES (?, ?, ?, 'purgeTest', ?, 201, ?, ?)",
                id,
                UUID.randomUUID(),
                UUID.randomUUID(),
                new byte[32],
                STORED_BODY,
                createdAt.atOffset(ZoneOffset.UTC));
        inserted.add(id);
        return id;
    }

    private List<UUID> remaining() {
        return namedJdbc.queryForList(
                "SELECT id FROM fidju." + table() + " WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", inserted),
                UUID.class);
    }
}
