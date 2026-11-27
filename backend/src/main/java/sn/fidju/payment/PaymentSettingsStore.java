package sn.fidju.payment;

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
 * Accès à la table {@code payment_settings} (une seule ligne, migration V41) et à son journal
 * {@code payment_settings_changes}. Interne au module.
 *
 * <p>Aucune valeur par défaut du délai d'attente : la table est vide tant qu'aucune saisie n'a réussi. La durée de
 * séjour des courses impayées vaut alors la valeur décidée ({@link PaymentSettingsRules#DECIDED_LISTING_DAYS}). Les
 * écritures se font dans la transaction de l'appelant ({@link PaymentSettingsAdministration}), qui prend d'abord
 * {@link #lock()} : deux saisies concurrentes passent l'une après l'autre, y compris la toute première.
 */
@Component
class PaymentSettingsStore {

    /** Identifiant de l'unique ligne ({@code CHECK (id = 1)}) : une constante de structure, pas un paramètre. */
    static final short ROW_ID = 1;

    /** Clé du verrou consultatif de transaction qui sérialise les saisies (préfixe propre au module). */
    static final long LOCK_KEY = 0x50415953_45545447L;

    private static final String LOCK = "SELECT pg_advisory_xact_lock(:lockKey)";

    private static final String SELECT = "SELECT mobile_payment_timeout_seconds, unpaid_ride_listing_days"
            + " FROM fidju.payment_settings WHERE id = :id";

    private static final String INSERT = "INSERT INTO fidju.payment_settings"
            + " (id, mobile_payment_timeout_seconds, unpaid_ride_listing_days, updated_by_user_id, updated_at)"
            + " VALUES (:id, :timeout, :listingDays, :authorId, :changedAt)";

    private static final String UPDATE = "UPDATE fidju.payment_settings SET mobile_payment_timeout_seconds = :timeout,"
            + " unpaid_ride_listing_days = :listingDays, updated_by_user_id = :authorId, updated_at = :changedAt"
            + " WHERE id = :id";

    private static final String JOURNAL = "INSERT INTO fidju.payment_settings_changes"
            + " (id, changed_by_user_id, changed_at, previous_timeout_seconds, previous_unpaid_ride_listing_days,"
            + " new_timeout_seconds, new_unpaid_ride_listing_days)"
            + " VALUES (:id, :authorId, :changedAt, :previousTimeout, :previousListingDays, :timeout, :listingDays)";

    private final NamedParameterJdbcTemplate jdbc;

    PaymentSettingsStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Paramètres saisis, ou vide si rien n'a jamais été saisi (délai absent). */
    Optional<PaymentSettings> find() {
        return jdbc
                .query(SELECT, Map.of("id", ROW_ID), (rs, row) -> new PaymentSettings(
                        rs.getInt("mobile_payment_timeout_seconds"), rs.getInt("unpaid_ride_listing_days")))
                .stream()
                .findFirst();
    }

    /** Paramètres en vigueur : le délai est {@code null} et la durée de séjour vaut 90 tant que rien n'est saisi. */
    PaymentSettings current() {
        return find().orElseGet(() -> new PaymentSettings(null, PaymentSettingsRules.DECIDED_LISTING_DAYS));
    }

    /** Durée de séjour en vigueur dans {@code listUnpaidRides}, en jours de 24 heures. */
    int unpaidRideListingDays() {
        return current().unpaidRideListingDays();
    }

    /** Verrou consultatif de transaction, bloquant, libéré à la fin de la transaction en cours. */
    void lock() {
        jdbc.query(LOCK, Map.of("lockKey", LOCK_KEY), (ResultSetExtractor<Void>) resultSet -> null);
    }

    /** Première saisie : crée l'unique ligne. Le délai ne peut pas être {@code null}. */
    void insert(PaymentSettings settings, UUID authorId, Instant changedAt) {
        jdbc.update(INSERT, values(settings, authorId, changedAt).addValue("id", ROW_ID));
    }

    /** Remplace l'ensemble des paramètres de l'unique ligne. */
    void replace(PaymentSettings settings, UUID authorId, Instant changedAt) {
        jdbc.update(UPDATE, values(settings, authorId, changedAt).addValue("id", ROW_ID));
    }

    /**
     * Écrit la ligne de journal d'une modification.
     *
     * @param previous valeurs en vigueur avant la modification : délai {@code null} à la première saisie
     */
    void journal(UUID id, PaymentSettings previous, PaymentSettings current, UUID authorId, Instant changedAt) {
        MapSqlParameterSource parameters = values(current, authorId, changedAt)
                .addValue("id", id)
                .addValue("previousTimeout", previous.mobilePaymentTimeoutSeconds(), Types.INTEGER)
                .addValue("previousListingDays", previous.unpaidRideListingDays());
        jdbc.update(JOURNAL, parameters);
    }

    private static MapSqlParameterSource values(PaymentSettings settings, UUID authorId, Instant changedAt) {
        return new MapSqlParameterSource()
                .addValue("timeout", settings.mobilePaymentTimeoutSeconds())
                .addValue("listingDays", settings.unpaidRideListingDays())
                .addValue("authorId", authorId)
                .addValue("changedAt", changedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
    }
}
