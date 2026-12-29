package sn.fidju.driver;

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
 * Accès à la table {@code driver_settings} (une seule ligne, migration V70) et à son journal
 * {@code driver_settings_changes}. Les écritures se font dans la transaction de l'appelant
 * ({@link DriverSettingsAdministration}), qui prend d'abord {@link #lock()} : deux saisies concurrentes passent l'une
 * après l'autre, la toute première comprise, quand il n'existe encore aucune ligne à verrouiller.
 */
@Component
class DriverSettingsStore {

    /** Identifiant de l'unique ligne ({@code CHECK (id = 1)}) : une constante de structure, pas un paramètre. */
    static final short ROW_ID = 1;

    /** Clé du verrou consultatif de transaction qui sérialise les saisies (préfixe propre au module). */
    static final long LOCK_KEY = 0x44525653_45545447L;

    private static final String LOCK = "SELECT pg_advisory_xact_lock(:lockKey)";

    private static final String SELECT = "SELECT license_expiry_notice_days, planned_shift_tolerance_minutes"
            + " FROM fidju.driver_settings WHERE id = :id";

    private static final String INSERT = "INSERT INTO fidju.driver_settings"
            + " (id, license_expiry_notice_days, planned_shift_tolerance_minutes, updated_by_user_id, updated_at)"
            + " VALUES (:id, :noticeDays, :toleranceMinutes, :authorId, :changedAt)";

    private static final String UPDATE = "UPDATE fidju.driver_settings SET license_expiry_notice_days = :noticeDays,"
            + " planned_shift_tolerance_minutes = :toleranceMinutes, updated_by_user_id = :authorId,"
            + " updated_at = :changedAt WHERE id = :id";

    private static final String JOURNAL = "INSERT INTO fidju.driver_settings_changes"
            + " (id, changed_by_user_id, changed_at, previous_notice_days, previous_tolerance_minutes,"
            + " new_notice_days, new_tolerance_minutes)"
            + " VALUES (:id, :authorId, :changedAt, :previousNoticeDays, :previousToleranceMinutes,"
            + " :noticeDays, :toleranceMinutes)";

    private final NamedParameterJdbcTemplate jdbc;

    DriverSettingsStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Paramètres en vigueur, ou vide si rien n'a jamais été saisi. */
    Optional<DriverSettings> find() {
        return jdbc.query(SELECT, Map.of("id", ROW_ID), (rs, row) -> new DriverSettings(
                        rs.getInt("license_expiry_notice_days"), rs.getInt("planned_shift_tolerance_minutes")))
                .stream()
                .findFirst();
    }

    /** Verrou consultatif de transaction, bloquant, libéré à la fin de la transaction en cours. */
    void lock() {
        jdbc.query(LOCK, Map.of("lockKey", LOCK_KEY), (ResultSetExtractor<Void>) resultSet -> null);
    }

    /** Première saisie : crée l'unique ligne. */
    void insert(DriverSettings settings, UUID authorId, Instant changedAt) {
        jdbc.update(INSERT, values(settings, authorId, changedAt).addValue("id", ROW_ID));
    }

    /** Remplace l'ensemble des paramètres de l'unique ligne. */
    void replace(DriverSettings settings, UUID authorId, Instant changedAt) {
        jdbc.update(UPDATE, values(settings, authorId, changedAt).addValue("id", ROW_ID));
    }

    /** Ligne de journal d'une modification ; {@code previous} est {@code null} à la première saisie. */
    void journal(UUID id, DriverSettings previous, DriverSettings current, UUID authorId, Instant changedAt) {
        jdbc.update(JOURNAL, values(current, authorId, changedAt)
                .addValue("id", id)
                .addValue("previousNoticeDays",
                        previous == null ? null : previous.licenseExpiryNoticeDays(), Types.INTEGER)
                .addValue("previousToleranceMinutes",
                        previous == null ? null : previous.plannedShiftToleranceMinutes(), Types.INTEGER));
    }

    private static MapSqlParameterSource values(DriverSettings settings, UUID authorId, Instant changedAt) {
        return new MapSqlParameterSource()
                .addValue("noticeDays", settings.licenseExpiryNoticeDays())
                .addValue("toleranceMinutes", settings.plannedShiftToleranceMinutes())
                .addValue("authorId", authorId)
                .addValue("changedAt", changedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
    }
}
