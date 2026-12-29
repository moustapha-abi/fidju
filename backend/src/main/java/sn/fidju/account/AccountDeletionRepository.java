package sn.fidju.account;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import sn.fidju.shared.IdGenerator;

/** Tables {@code account_deletion_requests} et {@code account_deletion_events} (V65). */
@Repository
class AccountDeletionRepository {

    /** Demande dont la désactivation dans Keycloak n'est pas faite. */
    record Pending(UUID id, UUID userId, String channel) {}

    private static final String AWAITING_DEACTIVATION =
            "(status = 'RECEIVED' OR (status = 'FAILED' AND failure_step = 'DEACTIVATION'))";

    private final NamedParameterJdbcTemplate jdbc;
    private final IdGenerator ids;

    AccountDeletionRepository(NamedParameterJdbcTemplate jdbc, IdGenerator ids) {
        this.jdbc = jdbc;
        this.ids = ids;
    }

    /** Vrai si une demande de ce compte est en cours (pas encore effacée). */
    boolean hasPending(UUID userId) {
        return exists("SELECT EXISTS (SELECT 1 FROM fidju.account_deletion_requests WHERE user_id = :userId"
                + " AND status <> 'DATA_ERASED')", new MapSqlParameterSource("userId", userId));
    }

    /** Vrai si la demande en cours de ce compte a été faite avec cette clé d'idempotence. */
    boolean hasPendingWithKey(UUID userId, UUID key) {
        return exists("SELECT EXISTS (SELECT 1 FROM fidju.account_deletion_requests WHERE user_id = :userId"
                        + " AND idempotency_key = :key AND status <> 'DATA_ERASED')",
                new MapSqlParameterSource().addValue("userId", userId).addValue("key", key));
    }

    /** Écrit une demande {@code RECEIVED} faite depuis l'app et rend son identifiant. */
    UUID insert(UUID userId, UUID idempotencyKey, Instant requestedAt, Instant erasureDueAt) {
        UUID id = ids.newId();
        jdbc.update("INSERT INTO fidju.account_deletion_requests (id, user_id, channel, status, idempotency_key,"
                        + " requested_at, erasure_due_at) VALUES (:id, :userId, 'APP', 'RECEIVED', :key,"
                        + " :requestedAt, :erasureDueAt)",
                new MapSqlParameterSource()
                        .addValue("id", id)
                        .addValue("userId", userId)
                        .addValue("key", idempotencyKey)
                        .addValue("requestedAt", utc(requestedAt), Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("erasureDueAt", utc(erasureDueAt), Types.TIMESTAMP_WITH_TIMEZONE));
        return id;
    }

    /** Demande à désactiver, verrouillée jusqu'à la fin de la transaction ; vide si la désactivation est déjà faite. */
    Optional<Pending> lockAwaitingDeactivation(UUID id) {
        return jdbc.query("SELECT id, user_id, channel FROM fidju.account_deletion_requests WHERE id = :id AND "
                                + AWAITING_DEACTIVATION + " FOR UPDATE",
                        new MapSqlParameterSource("id", id),
                        (rs, row) -> new Pending(rs.getObject("id", UUID.class),
                                rs.getObject("user_id", UUID.class), rs.getString("channel")))
                .stream()
                .findFirst();
    }

    /** Demandes à reprendre : désactivation pas faite, dernier essai (ou demande) antérieur à {@code before}. */
    List<UUID> awaitingDeactivationSince(Instant before) {
        return jdbc.queryForList("SELECT id FROM fidju.account_deletion_requests WHERE " + AWAITING_DEACTIVATION
                        + " AND COALESCE(failed_at, requested_at) <= :before ORDER BY requested_at, id",
                new MapSqlParameterSource().addValue("before", utc(before), Types.TIMESTAMP_WITH_TIMEZONE),
                UUID.class);
    }

    void markDisabled(UUID id, Instant at) {
        jdbc.update("UPDATE fidju.account_deletion_requests SET status = 'ACCOUNT_DISABLED', disabled_at = :at,"
                        + " failure_step = NULL, failed_at = NULL, failed_attempts = 0 WHERE id = :id",
                new MapSqlParameterSource().addValue("id", id).addValue("at", utc(at), Types.TIMESTAMP_WITH_TIMEZONE));
    }

    void markDeactivationFailed(UUID id, Instant at) {
        jdbc.update("UPDATE fidju.account_deletion_requests SET status = 'FAILED', failure_step = 'DEACTIVATION',"
                        + " failed_at = :at, failed_attempts = failed_attempts + 1 WHERE id = :id",
                new MapSqlParameterSource().addValue("id", id).addValue("at", utc(at), Types.TIMESTAMP_WITH_TIMEZONE));
    }

    /** Ligne du journal d'audit : identifiants et codes seulement. */
    void journal(UUID requestId, UUID userId, String channel, String step, String outcome, String reason,
            boolean retry, Instant at) {
        jdbc.update("INSERT INTO fidju.account_deletion_events (id, deletion_request_id, user_id, occurred_at,"
                        + " channel, actor_id, step, outcome, reason, retry) VALUES (:id, :requestId, :userId, :at,"
                        + " :channel, :userId, :step, :outcome, :reason, :retry)",
                new MapSqlParameterSource()
                        .addValue("id", ids.newId())
                        .addValue("requestId", requestId, Types.OTHER)
                        .addValue("userId", userId)
                        .addValue("at", utc(at), Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("channel", channel)
                        .addValue("step", step)
                        .addValue("outcome", outcome)
                        .addValue("reason", reason, Types.VARCHAR)
                        .addValue("retry", retry));
    }

    private boolean exists(String sql, MapSqlParameterSource parameters) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, parameters, Boolean.class));
    }

    private static Object utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
