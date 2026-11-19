package sn.fidju.dispatch;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Accès à la table {@code dispatch_settings} (une seule ligne, migration V32) et à son journal
 * {@code dispatch_settings_changes}. Interne au module.
 *
 * <p>Aucune valeur par défaut : la table est vide tant qu'aucune saisie n'a réussi. Les écritures se font dans la
 * transaction de l'appelant ({@link DispatchSettingsAdministration}), qui prend d'abord {@link #lock()} : deux saisies
 * concurrentes passent l'une après l'autre, y compris la toute première, quand il n'existe encore aucune ligne à
 * verrouiller.
 */
@Component
class DispatchSettingsStore {

    /** Identifiant de l'unique ligne ({@code CHECK (id = 1)}) : une constante de structure, pas un paramètre. */
    static final short ROW_ID = 1;

    /** Clé du verrou consultatif de transaction qui sérialise les saisies (préfixe propre au module). */
    static final long LOCK_KEY = 0x44535053_45545447L;

    private static final String LOCK = "SELECT pg_advisory_xact_lock(:lockKey)";

    private static final String SELECT = "SELECT search_radius_meters, offer_timeout_seconds, max_attempts"
            + " FROM fidju.dispatch_settings WHERE id = :id";

    private static final String INSERT = "INSERT INTO fidju.dispatch_settings"
            + " (id, search_radius_meters, offer_timeout_seconds, max_attempts, updated_by_user_id, updated_at)"
            + " VALUES (:id, :radius, :timeout, :attempts, :authorId, :changedAt)";

    private static final String UPDATE = "UPDATE fidju.dispatch_settings SET search_radius_meters = :radius,"
            + " offer_timeout_seconds = :timeout, max_attempts = :attempts, updated_by_user_id = :authorId,"
            + " updated_at = :changedAt WHERE id = :id";

    private static final String JOURNAL = "INSERT INTO fidju.dispatch_settings_changes"
            + " (id, changed_by_user_id, changed_at, previous_radius_meters, previous_timeout_seconds,"
            + " previous_max_attempts, new_radius_meters, new_timeout_seconds, new_max_attempts)"
            + " VALUES (:id, :authorId, :changedAt, :previousRadius, :previousTimeout, :previousAttempts,"
            + " :radius, :timeout, :attempts)";

    private final NamedParameterJdbcTemplate jdbc;

    DispatchSettingsStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Paramètres en vigueur, ou vide si rien n'a jamais été saisi. */
    Optional<DispatchSettings> find() {
        return jdbc.query(SELECT, Map.of("id", ROW_ID), (rs, row) -> new DispatchSettings(
                        rs.getInt("search_radius_meters"), rs.getInt("offer_timeout_seconds"), rs.getInt("max_attempts")))
                .stream()
                .findFirst();
    }

    /** Verrou consultatif de transaction, bloquant, libéré à la fin de la transaction en cours. */
    void lock() {
        jdbc.query(LOCK, Map.of("lockKey", LOCK_KEY), (ResultSetExtractor<Void>) resultSet -> null);
    }

    /** Première saisie : crée l'unique ligne. */
    void insert(DispatchSettings settings, UUID authorId, Instant changedAt) {
        jdbc.update(INSERT, values(settings, authorId, changedAt).addValue("id", ROW_ID));
    }

    /** Remplace l'ensemble des paramètres de l'unique ligne. */
    void replace(DispatchSettings settings, UUID authorId, Instant changedAt) {
        jdbc.update(UPDATE, values(settings, authorId, changedAt).addValue("id", ROW_ID));
    }

    /**
     * Écrit la ligne de journal d'une modification.
     *
     * @param previous anciennes valeurs, {@code null} à la première saisie
     */
    void journal(UUID id, DispatchSettings previous, DispatchSettings current, UUID authorId, Instant changedAt) {
        MapSqlParameterSource parameters = values(current, authorId, changedAt)
                .addValue("id", id)
                .addValue("previousRadius", previous == null ? null : previous.searchRadiusMeters(), Types.INTEGER)
                .addValue("previousTimeout", previous == null ? null : previous.offerTimeoutSeconds(), Types.INTEGER)
                .addValue("previousAttempts", previous == null ? null : previous.maxAttempts(), Types.INTEGER);
        jdbc.update(JOURNAL, parameters);
    }

    private static MapSqlParameterSource values(DispatchSettings settings, UUID authorId, Instant changedAt) {
        return new MapSqlParameterSource()
                .addValue("radius", settings.searchRadiusMeters())
                .addValue("timeout", settings.offerTimeoutSeconds())
                .addValue("attempts", settings.maxAttempts())
                .addValue("authorId", authorId)
                .addValue("changedAt", changedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
    }
}
