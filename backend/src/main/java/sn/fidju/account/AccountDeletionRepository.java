package sn.fidju.account;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import sn.fidju.shared.IdGenerator;
import sn.fidju.shared.PhoneNumber;

/** Tables {@code account_deletion_requests} et {@code account_deletion_events} (V65, V68, V73). */
@Repository
class AccountDeletionRepository {

    /** Demande dont la désactivation dans Keycloak n'est pas faite, avec son auteur et sa référence. */
    record Pending(UUID id, UUID userId, String channel, UUID requestedById, String requestReference) {}

    /** Demande à effacer, verrouillée ; {@code retry} : un effacement a déjà échoué. */
    record Due(Pending request, boolean retry) {}

    /** Demande à écrire. Depuis l'app : clé d'idempotence ; au back-office : référence et date de réception. */
    record NewRequest(
            UUID userId,
            String channel,
            UUID idempotencyKey,
            String requestReference,
            Instant receivedAt,
            UUID requestedById,
            Role requestedByRole,
            Instant requestedAt,
            Instant erasureDueAt) {}

    /** Ligne du suivi, avec le numéro du compte tant qu'il existe. */
    record Tracked(
            UUID id,
            UUID userId,
            String channel,
            String status,
            String requestReference,
            UUID requestedById,
            String requestedByRole,
            Instant requestedAt,
            Instant receivedAt,
            Instant disabledAt,
            Instant erasureDueAt,
            Instant erasedAt,
            String failureStep,
            Instant failedAt,
            int failedAttempts,
            PhoneNumber phoneNumber) {}

    /** Filtres de {@code listAccountDeletionRequests} ; {@code null} : pas de filtre. */
    record Filter(String status, String channel, Boolean overdue) {}

    private static final String AWAITING_DEACTIVATION =
            "(status = 'RECEIVED' OR (status = 'FAILED' AND failure_step = 'DEACTIVATION'))";

    /**
     * Échéance passée, désactivation faite ; après un échec d'effacement, pas avant l'intervalle de reprise. Une demande
     * sans échéance n'est jamais retenue.
     */
    private static final String DUE_FOR_ERASURE = "erasure_due_at <= :now AND (status = 'ACCOUNT_DISABLED'"
            + " OR (status = 'FAILED' AND failure_step = 'ERASURE' AND failed_at <= :retryBefore))";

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

    /** Demande de ce compte enregistrée et pas encore effacée. */
    Optional<UUID> pendingRequestId(UUID userId) {
        return jdbc.queryForList("SELECT id FROM fidju.account_deletion_requests WHERE user_id = :userId"
                        + " AND status <> 'DATA_ERASED'", new MapSqlParameterSource("userId", userId), UUID.class)
                .stream()
                .findFirst();
    }

    /** Vrai si les données de ce compte ont été effacées à la suite d'une demande. */
    boolean hasErased(UUID userId) {
        return exists("SELECT EXISTS (SELECT 1 FROM fidju.account_deletion_requests WHERE user_id = :userId"
                + " AND status = 'DATA_ERASED')", new MapSqlParameterSource("userId", userId));
    }

    /** Écrit une demande {@code RECEIVED} et rend son identifiant. */
    UUID insert(NewRequest request) {
        UUID id = ids.newId();
        jdbc.update("INSERT INTO fidju.account_deletion_requests (id, user_id, channel, status, idempotency_key,"
                        + " request_reference, received_at, requested_by_id, requested_by_role, requested_at,"
                        + " erasure_due_at) VALUES (:id, :userId, :channel, 'RECEIVED', :key, :reference,"
                        + " :receivedAt, :requestedById, :requestedByRole, :requestedAt, :erasureDueAt)",
                new MapSqlParameterSource()
                        .addValue("id", id)
                        .addValue("userId", request.userId())
                        .addValue("channel", request.channel())
                        .addValue("key", request.idempotencyKey(), Types.OTHER)
                        .addValue("reference", request.requestReference(), Types.VARCHAR)
                        .addValue("receivedAt", utc(request.receivedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("requestedById", request.requestedById())
                        .addValue("requestedByRole", request.requestedByRole().name())
                        .addValue("requestedAt", utc(request.requestedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("erasureDueAt", utc(request.erasureDueAt()), Types.TIMESTAMP_WITH_TIMEZONE));
        return id;
    }

    /**
     * Donne leur échéance, {@code requestedAt} plus {@code delayDays} jours, aux demandes non effacées qui n'en ont pas,
     * et rend leur nombre. Une échéance déjà fixée ne change pas.
     */
    int completeErasureDueDates(int delayDays) {
        return jdbc.update("UPDATE fidju.account_deletion_requests"
                        + " SET erasure_due_at = requested_at + :days * INTERVAL '24 hours'"
                        + " WHERE erasure_due_at IS NULL AND status <> 'DATA_ERASED'",
                new MapSqlParameterSource("days", delayDays));
    }

    /** Demande de cet identifiant, pour le suivi. */
    Optional<Tracked> find(UUID id) {
        return jdbc.query(TRACKED + " WHERE r.id = :id", new MapSqlParameterSource("id", id),
                        AccountDeletionRepository::tracked)
                .stream()
                .findFirst();
    }

    /**
     * Demandes par {@code requestedAt} décroissant puis {@code id}, après {@code after} s'il est donné. En retard :
     * échéance passée à {@code now} et données pas effacées.
     */
    List<Tracked> list(Filter filter, UserCursor.Key after, Instant now, int limit) {
        StringBuilder sql = new StringBuilder(TRACKED).append(" WHERE TRUE");
        MapSqlParameterSource parameters = new MapSqlParameterSource("limit", limit);
        if (filter.status() != null) {
            sql.append(" AND r.status = :status");
            parameters.addValue("status", filter.status());
        }
        if (filter.channel() != null) {
            sql.append(" AND r.channel = :channel");
            parameters.addValue("channel", filter.channel());
        }
        if (filter.overdue() != null) {
            sql.append(" AND (r.erasure_due_at IS NOT NULL AND r.erasure_due_at < :now"
                    + " AND r.status <> 'DATA_ERASED') = :overdue");
            parameters.addValue("now", utc(now), Types.TIMESTAMP_WITH_TIMEZONE);
            parameters.addValue("overdue", filter.overdue());
        }
        if (after != null) {
            sql.append(" AND (r.requested_at < :afterAt OR (r.requested_at = :afterAt AND r.id > :afterId))");
            parameters.addValue("afterAt", utc(after.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE);
            parameters.addValue("afterId", after.id());
        }
        sql.append(" ORDER BY r.requested_at DESC, r.id LIMIT :limit");
        return jdbc.query(sql.toString(), parameters, AccountDeletionRepository::tracked);
    }

    /** Demande à désactiver, verrouillée jusqu'à la fin de la transaction ; vide si la désactivation est déjà faite. */
    Optional<Pending> lockAwaitingDeactivation(UUID id) {
        return jdbc.query("SELECT id, user_id, channel, requested_by_id, request_reference"
                                + " FROM fidju.account_deletion_requests WHERE id = :id AND "
                                + AWAITING_DEACTIVATION + " FOR UPDATE",
                        new MapSqlParameterSource("id", id),
                        (rs, row) -> pending(rs))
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

    /** Demandes à effacer, de la plus ancienne échéance à la plus récente. */
    List<UUID> dueForErasure(Instant now, Instant retryBefore) {
        return jdbc.queryForList("SELECT id FROM fidju.account_deletion_requests WHERE " + DUE_FOR_ERASURE
                        + " ORDER BY erasure_due_at, id",
                due(now, retryBefore), UUID.class);
    }

    /** Demande à effacer, verrouillée jusqu'à la fin de la transaction ; vide si elle ne l'est plus. */
    Optional<Due> lockDueForErasure(UUID id, Instant now, Instant retryBefore) {
        return jdbc.query("SELECT id, user_id, channel, requested_by_id, request_reference, status"
                                + " FROM fidju.account_deletion_requests WHERE id = :id AND " + DUE_FOR_ERASURE
                                + " FOR UPDATE",
                        due(now, retryBefore).addValue("id", id),
                        (rs, row) -> new Due(pending(rs), rs.getString("status").equals("FAILED")))
                .stream()
                .findFirst();
    }

    void markErased(UUID id, Instant at) {
        jdbc.update("UPDATE fidju.account_deletion_requests SET status = 'DATA_ERASED', erased_at = :at,"
                        + " failure_step = NULL, failed_at = NULL, failed_attempts = 0 WHERE id = :id",
                new MapSqlParameterSource().addValue("id", id).addValue("at", utc(at), Types.TIMESTAMP_WITH_TIMEZONE));
    }

    /**
     * Enregistre l'échec de l'effacement et rend la demande, {@code retry} si ce n'est pas le premier ; vide si la
     * demande n'attend plus son effacement (un autre exemplaire du cœur l'a effacée).
     */
    Optional<Due> markErasureFailed(UUID id, Instant at) {
        return jdbc.query("UPDATE fidju.account_deletion_requests SET status = 'FAILED', failure_step = 'ERASURE',"
                                + " failed_at = :at, failed_attempts = failed_attempts + 1 WHERE id = :id"
                                + " AND (status = 'ACCOUNT_DISABLED'"
                                + " OR (status = 'FAILED' AND failure_step = 'ERASURE'))"
                                + " RETURNING id, user_id, channel, requested_by_id, request_reference,"
                                + " failed_attempts",
                        new MapSqlParameterSource()
                                .addValue("id", id)
                                .addValue("at", utc(at), Types.TIMESTAMP_WITH_TIMEZONE),
                        (rs, row) -> new Due(pending(rs), rs.getInt("failed_attempts") > 1))
                .stream()
                .findFirst();
    }

    /**
     * Retire les demandes de code SMS et l'état des essais de ce numéro (tables V4), et les réponses mémorisées de
     * {@code requestOtp}, dont l'appelant est dérivé du numéro.
     */
    void deleteLoginTraces(PhoneNumber phoneNumber) {
        MapSqlParameterSource parameters = new MapSqlParameterSource("phoneNumber", phoneNumber.value());
        // Même ordre de verrous que OtpService (état du numéro d'abord, puis ses demandes), pour éviter un
        // interblocage avec une demande ou une vérification de code concurrente.
        jdbc.update("DELETE FROM fidju.otp_phone_states WHERE phone_number = :phoneNumber", parameters);
        jdbc.update("DELETE FROM fidju.otp_requests WHERE phone_number = :phoneNumber", parameters);
        jdbc.update("DELETE FROM fidju.account_idempotent_requests WHERE caller_id = :callerId"
                        + " AND operation = :operation",
                new MapSqlParameterSource()
                        .addValue("callerId", OtpRequestController.callerOf(phoneNumber))
                        .addValue("operation", OtpRequestController.OPERATION));
    }

    /** Ligne du journal d'audit : identifiants, codes et référence de la demande seulement. */
    void journal(UUID requestId, UUID userId, String channel, UUID actorId, String requestReference, String step,
            String outcome, String reason, boolean retry, Instant at) {
        jdbc.update("INSERT INTO fidju.account_deletion_events (id, deletion_request_id, user_id, occurred_at,"
                        + " channel, actor_id, request_reference, step, outcome, reason, retry) VALUES (:id,"
                        + " :requestId, :userId, :at, :channel, :actorId, :reference, :step, :outcome, :reason,"
                        + " :retry)",
                new MapSqlParameterSource()
                        .addValue("id", ids.newId())
                        .addValue("requestId", requestId, Types.OTHER)
                        .addValue("userId", userId)
                        .addValue("at", utc(at), Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("channel", channel)
                        .addValue("actorId", actorId)
                        .addValue("reference", requestReference, Types.VARCHAR)
                        .addValue("step", step)
                        .addValue("outcome", outcome)
                        .addValue("reason", reason, Types.VARCHAR)
                        .addValue("retry", retry));
    }

    private static final String TRACKED = "SELECT r.id, r.user_id, r.channel, r.status, r.request_reference,"
            + " r.requested_by_id, r.requested_by_role, r.requested_at, r.received_at, r.disabled_at,"
            + " r.erasure_due_at, r.erased_at, r.failure_step, r.failed_at, r.failed_attempts, u.phone_number"
            + " FROM fidju.account_deletion_requests r LEFT JOIN fidju.users u ON u.id = r.user_id";

    private static Tracked tracked(ResultSet rs, int row) throws SQLException {
        String phone = rs.getString("phone_number");
        return new Tracked(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("channel"),
                rs.getString("status"),
                rs.getString("request_reference"),
                rs.getObject("requested_by_id", UUID.class),
                rs.getString("requested_by_role"),
                instant(rs, "requested_at"),
                instant(rs, "received_at"),
                instant(rs, "disabled_at"),
                instant(rs, "erasure_due_at"),
                instant(rs, "erased_at"),
                rs.getString("failure_step"),
                instant(rs, "failed_at"),
                rs.getInt("failed_attempts"),
                phone == null ? null : PhoneNumber.of(phone));
    }

    private static Pending pending(ResultSet rs) throws SQLException {
        return new Pending(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getString("channel"), rs.getObject("requested_by_id", UUID.class),
                rs.getString("request_reference"));
    }

    private static MapSqlParameterSource due(Instant now, Instant retryBefore) {
        return new MapSqlParameterSource()
                .addValue("now", utc(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("retryBefore", utc(retryBefore), Types.TIMESTAMP_WITH_TIMEZONE);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private boolean exists(String sql, MapSqlParameterSource parameters) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, parameters, Boolean.class));
    }

    private static Object utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
