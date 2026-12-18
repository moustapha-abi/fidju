package sn.fidju.safety;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import sn.fidju.shared.PhoneNumber;

/**
 * Accès à la table {@code safety_escalation_settings} (une seule ligne, migration V46) et à son journal
 * {@code safety_escalation_settings_changes}. Interne au module.
 *
 * <p>Aucune valeur par défaut : la table est vide tant qu'aucune saisie n'a réussi. Les écritures se font dans la
 * transaction de l'appelant ({@link SafetySettingsAdministration}), qui prend d'abord {@link #lock()} : deux saisies
 * concurrentes passent l'une après l'autre, y compris la toute première.
 *
 * <p>Les numéros sont écrits et lus sous forme d'une chaîne séparée par des virgules ({@code string_to_array},
 * {@code array_to_string}) : le format {@code PhoneNumber} ne contient jamais de virgule. Le journal ne reçoit que des
 * numéros masqués.
 */
@Component
class SafetySettingsStore {

    /** Identifiant de l'unique ligne ({@code CHECK (id = 1)}) : une constante de structure, pas un paramètre. */
    static final short ROW_ID = 1;

    /** Clé du verrou consultatif de transaction qui sérialise les saisies (préfixe propre au module). */
    static final long LOCK_KEY = 0x53414645_45534354L;

    private static final String SEPARATOR = ",";

    private static final String LOCK = "SELECT pg_advisory_xact_lock(:lockKey)";

    private static final String LOCK_SHARED = "SELECT pg_advisory_xact_lock_shared(:lockKey)";

    private static final String TIMEOUT =
            "SELECT acknowledgement_timeout_seconds FROM fidju.safety_escalation_settings WHERE id = :id";

    private static final String SELECT = "SELECT acknowledgement_timeout_seconds,"
            + " array_to_string(escalation_phone_numbers, ',') AS phone_numbers"
            + " FROM fidju.safety_escalation_settings WHERE id = :id";

    private static final String INSERT = "INSERT INTO fidju.safety_escalation_settings"
            + " (id, acknowledgement_timeout_seconds, escalation_phone_numbers, updated_by_user_id, updated_at)"
            + " VALUES (:id, :timeout, string_to_array(:phoneNumbers, ','), :authorId, :changedAt)";

    private static final String UPDATE = "UPDATE fidju.safety_escalation_settings SET"
            + " acknowledgement_timeout_seconds = :timeout,"
            + " escalation_phone_numbers = string_to_array(:phoneNumbers, ','),"
            + " updated_by_user_id = :authorId, updated_at = :changedAt WHERE id = :id";

    private static final String JOURNAL = "INSERT INTO fidju.safety_escalation_settings_changes"
            + " (id, changed_by_user_id, changed_at, previous_timeout_seconds, new_timeout_seconds,"
            + " previous_phone_count, new_phone_count, previous_masked_numbers, new_masked_numbers)"
            + " VALUES (:id, :authorId, :changedAt, :previousTimeout, :timeout, :previousCount, :count,"
            + " string_to_array(:previousMasked, ','), string_to_array(:masked, ','))";

    private final NamedParameterJdbcTemplate jdbc;

    SafetySettingsStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Paramètres en vigueur, ou vide si rien n'a jamais été saisi. */
    Optional<SafetyEscalationSettings> find() {
        return jdbc
                .query(SELECT, Map.of("id", ROW_ID), (rs, row) -> new SafetyEscalationSettings(
                        rs.getInt("acknowledgement_timeout_seconds"),
                        Arrays.stream(rs.getString("phone_numbers").split(SEPARATOR))
                                .map(PhoneNumber::of)
                                .toList()))
                .stream()
                .findFirst();
    }

    /**
     * Délai d'accusé de réception en vigueur, seul, ou vide si rien n'a jamais été saisi. Ne lit ni ne valide aucun
     * numéro : le déclenchement d'une alerte n'a pas à les charger (minimisation, et un numéro stocké illisible ne doit
     * jamais faire échouer une alerte).
     */
    Optional<Integer> findAcknowledgementTimeout() {
        return jdbc
                .query(TIMEOUT, Map.of("id", ROW_ID), (rs, row) -> rs.getInt("acknowledgement_timeout_seconds"))
                .stream()
                .findFirst();
    }

    /** Verrou consultatif de transaction, bloquant, libéré à la fin de la transaction en cours. */
    void lock() {
        jdbc.query(LOCK, Map.of("lockKey", LOCK_KEY), (ResultSetExtractor<Void>) resultSet -> null);
    }

    /**
     * Verrou consultatif de transaction partagé, sur la même clé que {@link #lock()} : pris par le déclenchement d'une
     * alerte avant de lire le délai et de créer l'alerte, il attend la fin d'une saisie en cours et empêche une saisie
     * de s'intercaler, même quand la table est encore vide. Plusieurs alertes le prennent ensemble sans s'attendre.
     * Libéré à la fin de la transaction en cours.
     */
    void lockShared() {
        jdbc.query(LOCK_SHARED, Map.of("lockKey", LOCK_KEY), (ResultSetExtractor<Void>) resultSet -> null);
    }

    /** Première saisie : crée l'unique ligne. */
    void insert(SafetyEscalationSettings settings, UUID authorId, Instant changedAt) {
        jdbc.update(INSERT, values(settings, authorId, changedAt).addValue("id", ROW_ID));
    }

    /** Remplace l'ensemble des paramètres de l'unique ligne. */
    void replace(SafetyEscalationSettings settings, UUID authorId, Instant changedAt) {
        jdbc.update(UPDATE, values(settings, authorId, changedAt).addValue("id", ROW_ID));
    }

    /**
     * Écrit la ligne de journal d'une modification : délais, nombres de numéros et numéros masqués seulement.
     *
     * @param previous paramètres en vigueur avant la modification, {@code null} à la première saisie
     */
    void journal(
            UUID id, SafetyEscalationSettings previous, SafetyEscalationSettings current, UUID authorId, Instant changedAt) {
        List<PhoneNumber> previousNumbers = previous == null ? List.of() : previous.phoneNumbers();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("authorId", authorId)
                .addValue("changedAt", changedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("previousTimeout", previous == null ? null : previous.acknowledgementTimeoutSeconds(), Types.INTEGER)
                .addValue("timeout", current.acknowledgementTimeoutSeconds())
                .addValue("previousCount", previousNumbers.size())
                .addValue("count", current.phoneNumbers().size())
                .addValue("previousMasked", masked(previousNumbers))
                .addValue("masked", masked(current.phoneNumbers()));
        jdbc.update(JOURNAL, parameters);
    }

    private static MapSqlParameterSource values(SafetyEscalationSettings settings, UUID authorId, Instant changedAt) {
        return new MapSqlParameterSource()
                .addValue("timeout", settings.acknowledgementTimeoutSeconds())
                .addValue("phoneNumbers", String.join(SEPARATOR, settings.phoneNumbers().stream().map(PhoneNumber::value).toList()))
                .addValue("authorId", authorId)
                .addValue("changedAt", changedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
    }

    /** Forme du contrat d'API (« +22177*****67 »), voir {@link PhoneNumber#escalationAuditMasked()} : trace d'audit seulement. */
    private static String masked(List<PhoneNumber> numbers) {
        return String.join(SEPARATOR, numbers.stream().map(PhoneNumber::escalationAuditMasked).toList());
    }
}
