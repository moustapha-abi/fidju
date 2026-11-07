package sn.fidju.shared;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/**
 * Suppression des réponses mémorisées d'une table d'idempotence (ADR 0047, point 6 ; ADR 0048, point 6) : les lignes
 * dont la création ({@code created_at}) est antérieure à l'heure du cœur ({@link Clock}) moins la durée de conservation
 * sont supprimées. Une ligne créée exactement à la limite est gardée.
 *
 * <p>Ce n'est pas un composant : chaque module garde sa table et la déclare lui-même, avec sa durée et sa tâche
 * planifiée (par exemple {@code sn.fidju.driver.DriverIdempotentResponsePurge}). Ce paquet ne connaît aucune table d'un
 * module ; il ne fait que la requête, le calcul de la limite et le journal, communs à toutes les tables
 * {@code <module>_idempotent_requests} (même structure, V5 et suivantes).
 *
 * <p>Le journal applicatif ne donne que le nom de la table, la limite et le nombre de lignes supprimées : jamais une
 * clé, un appelant ni le contenu d'une réponse. La suppression est faite sous le rôle d'exécution {@code fidju_app},
 * qui a le droit {@code DELETE} sur ces tables ({@code infra/recette/postgres/roles-coeur.sh} ;
 * {@code afterMigrate.sql} ne le retire pas).
 */
public final class IdempotentResponsePurge {

    private static final Logger log = LoggerFactory.getLogger(IdempotentResponsePurge.class);

    /** Seules les tables d'idempotence d'un module, sous ce nom, sont acceptées : le nom entre dans la requête. */
    private static final Pattern TABLE = Pattern.compile("[a-z]+_idempotent_requests");

    private final NamedParameterJdbcTemplate jdbc;
    private final String table;
    private final Duration retention;
    private final Clock clock;
    private final String delete;

    /**
     * @param jdbc accès à la base, sous le rôle d'exécution du cœur
     * @param table table du module dans le schéma {@code fidju}, de la forme {@code <module>_idempotent_requests}
     * @param retention durée de conservation d'une réponse mémorisée après sa création, strictement positive
     * @param clock horloge du cœur
     */
    public IdempotentResponsePurge(NamedParameterJdbcTemplate jdbc, String table, Duration retention, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        if (table == null || !TABLE.matcher(table).matches()) {
            throw new IllegalArgumentException("Table d'idempotence invalide : " + table);
        }
        if (retention == null || retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException("Durée de conservation invalide pour " + table + " : " + retention);
        }
        this.table = table;
        this.retention = retention;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.delete = "DELETE FROM fidju." + table + " WHERE created_at < :cutoff";
    }

    /**
     * Contrôle d'une durée de conservation lue dans la configuration : une valeur absente, nulle ou négative empêche le
     * cœur de démarrer, avec un message qui nomme la propriété.
     *
     * @param retention valeur lue
     * @param property nom complet de la propriété
     * @return la valeur, inchangée
     */
    public static Duration requirePositiveRetention(Duration retention, String property) {
        if (retention == null || retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException(
                    property + " doit être une durée strictement positive, reçu : " + retention);
        }
        return retention;
    }

    /**
     * Supprime les réponses mémorisées plus anciennes que la durée de conservation.
     *
     * @return nombre de lignes supprimées
     */
    public int purge() {
        Instant cutoff = cutoff(clock.instant());
        int deleted = jdbc.update(delete, new MapSqlParameterSource("cutoff", cutoff.atOffset(ZoneOffset.UTC)));
        if (deleted > 0) {
            log.info(
                    "{} réponse(s) mémorisée(s) supprimée(s) de {} : création antérieure à {} (conservation {}).",
                    deleted,
                    table,
                    cutoff,
                    retention);
        }
        return deleted;
    }

    /** Limite de conservation : une ligne créée avant cet instant est supprimée. */
    public Instant cutoff(Instant now) {
        return now.minus(retention);
    }

    public String table() {
        return table;
    }

    public Duration retention() {
        return retention;
    }
}
