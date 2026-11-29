package sn.fidju.tracking;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import sn.fidju.tracking.TrackingSettings.ReportingIntervals;

/**
 * Accès à la table {@code tracking_settings} (une seule ligne, migration V50) et à son journal
 * {@code tracking_settings_changes}. Interne au module.
 *
 * <p>Aucune valeur par défaut : la table est vide tant qu'aucune saisie n'a réussi. Les écritures se font dans la
 * transaction de l'appelant ({@link TrackingSettingsAdministration}), qui prend d'abord {@link #lock()} : deux saisies
 * concurrentes passent l'une après l'autre, y compris la toute première.
 *
 * <p>Les heures d'ouverture sont écrites et lues comme un document {@code jsonb} de la forme du schéma
 * {@code OperatingHours} ; la lecture repasse par les règles de saisie ({@link TrackingSettingsRules}). Le journal
 * reçoit l'ensemble des paramètres, anciens et nouveaux, au format du schéma {@code TrackingSettings}.
 */
@Component
class TrackingSettingsStore {

    /** Identifiant de l'unique ligne ({@code CHECK (id = 1)}) : une constante de structure, pas un paramètre. */
    static final short ROW_ID = 1;

    /** Clé du verrou consultatif de transaction qui sérialise les saisies (préfixe propre au module). */
    static final long LOCK_KEY = 0x54524B53_45545447L;

    private static final String LOCK = "SELECT pg_advisory_xact_lock(:lockKey)";

    private static final String SELECT = "SELECT idle_seconds, on_ride_seconds, off_duty_seconds,"
            + " operating_hours::text AS operating_hours, off_duty_movement_threshold_meters,"
            + " silent_tablet_threshold_seconds, max_batch_size FROM fidju.tracking_settings WHERE id = :id";

    private static final String SELECT_MAX_BATCH_SIZE =
            "SELECT max_batch_size FROM fidju.tracking_settings WHERE id = :id";

    private static final String SELECT_SILENT_THRESHOLD =
            "SELECT silent_tablet_threshold_seconds FROM fidju.tracking_settings WHERE id = :id";

    private static final String INSERT = "INSERT INTO fidju.tracking_settings"
            + " (id, idle_seconds, on_ride_seconds, off_duty_seconds, operating_hours,"
            + " off_duty_movement_threshold_meters, silent_tablet_threshold_seconds, max_batch_size,"
            + " updated_by_user_id, updated_at)"
            + " VALUES (:id, :idle, :onRide, :offDuty, CAST(:operatingHours AS jsonb), :offDutyThreshold,"
            + " :silentThreshold, :maxBatchSize, :authorId, :changedAt)";

    private static final String UPDATE = "UPDATE fidju.tracking_settings SET"
            + " idle_seconds = :idle, on_ride_seconds = :onRide, off_duty_seconds = :offDuty,"
            + " operating_hours = CAST(:operatingHours AS jsonb),"
            + " off_duty_movement_threshold_meters = :offDutyThreshold,"
            + " silent_tablet_threshold_seconds = :silentThreshold, max_batch_size = :maxBatchSize,"
            + " updated_by_user_id = :authorId, updated_at = :changedAt WHERE id = :id";

    private static final String JOURNAL = "INSERT INTO fidju.tracking_settings_changes"
            + " (id, changed_by_user_id, changed_at, previous_settings, new_settings)"
            + " VALUES (:id, :authorId, :changedAt, CAST(:previous AS jsonb), CAST(:current AS jsonb))";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    TrackingSettingsStore(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    /** Paramètres en vigueur, ou vide si rien n'a jamais été saisi. */
    Optional<TrackingSettings> find() {
        return jdbc
                .query(SELECT, Map.of("id", ROW_ID), (rs, row) -> new TrackingSettings(
                        new ReportingIntervals(
                                rs.getInt("idle_seconds"), rs.getInt("on_ride_seconds"), rs.getInt("off_duty_seconds")),
                        TrackingSettingsRules.operatingHours(readTree(rs.getString("operating_hours"))),
                        rs.getInt("off_duty_movement_threshold_meters"),
                        rs.getInt("silent_tablet_threshold_seconds"),
                        rs.getInt("max_batch_size")))
                .stream()
                .findFirst();
    }

    /**
     * Taille maximale d'un lot en vigueur, vide si les paramètres n'ont jamais été saisis. Lue à chaque appel : une
     * nouvelle valeur vaut dès le lot suivant.
     */
    OptionalInt maxBatchSize() {
        List<Integer> values = jdbc.queryForList(SELECT_MAX_BATCH_SIZE, Map.of("id", ROW_ID), Integer.class);
        return values.isEmpty() ? OptionalInt.empty() : OptionalInt.of(values.get(0));
    }

    /**
     * Délai de la tablette silencieuse en vigueur, vide si les paramètres n'ont jamais été saisis (aucune alerte, aucun
     * filtre d'ancienneté). Lu à chaque appel : une nouvelle valeur vaut dès la vérification suivante.
     */
    Optional<Duration> silentTabletThreshold() {
        return jdbc.queryForList(SELECT_SILENT_THRESHOLD, Map.of("id", ROW_ID), Integer.class).stream()
                .findFirst()
                .map(Duration::ofSeconds);
    }

    /** Verrou consultatif de transaction, bloquant, libéré à la fin de la transaction en cours. */
    void lock() {
        jdbc.query(LOCK, Map.of("lockKey", LOCK_KEY), (ResultSetExtractor<Void>) resultSet -> null);
    }

    /** Première saisie : crée l'unique ligne. */
    void insert(TrackingSettings settings, UUID authorId, Instant changedAt) {
        jdbc.update(INSERT, values(settings, authorId, changedAt).addValue("id", ROW_ID));
    }

    /** Remplace l'ensemble des paramètres de l'unique ligne. */
    void replace(TrackingSettings settings, UUID authorId, Instant changedAt) {
        jdbc.update(UPDATE, values(settings, authorId, changedAt).addValue("id", ROW_ID));
    }

    /**
     * Écrit la ligne de journal d'une modification : auteur, heure, anciennes et nouvelles valeurs.
     *
     * @param previous paramètres en vigueur avant la modification, {@code null} à la première saisie
     */
    void journal(UUID id, TrackingSettings previous, TrackingSettings current, UUID authorId, Instant changedAt) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("authorId", authorId)
                .addValue("changedAt", changedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("previous", previous == null ? null : write(previous), Types.VARCHAR)
                .addValue("current", write(current));
        jdbc.update(JOURNAL, parameters);
    }

    private MapSqlParameterSource values(TrackingSettings settings, UUID authorId, Instant changedAt) {
        return new MapSqlParameterSource()
                .addValue("idle", settings.reportingIntervals().idleSeconds())
                .addValue("onRide", settings.reportingIntervals().onRideSeconds())
                .addValue("offDuty", settings.reportingIntervals().offDutySeconds())
                .addValue("operatingHours", write(settings.operatingHours()))
                .addValue("offDutyThreshold", settings.offDutyMovementThresholdMeters())
                .addValue("silentThreshold", settings.silentTabletThresholdSeconds())
                .addValue("maxBatchSize", settings.maxBatchSize())
                .addValue("authorId", authorId)
                .addValue("changedAt", changedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
    }

    private String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Paramètres de suivi non sérialisables.", e);
        }
    }

    private com.fasterxml.jackson.databind.JsonNode readTree(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Heures d'ouverture illisibles en base.", e);
        }
    }
}
