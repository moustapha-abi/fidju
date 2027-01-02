package sn.fidju.payment;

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

/**
 * Dépôt interne des remboursements ({@code payment_refunds}, {@code payment_refund_journal} et les cumuls de
 * {@code payments}, migrations V74 et V79), dans la transaction en cours. Les écritures d'un paiement se font sous le
 * verrou de sa course. Motif, détail et commentaire : jamais dans les journaux applicatifs ; au journal d'audit, le motif est
 * recopié à la création et le commentaire à la saisie de l'issue.
 */
@Repository
class RefundStore {

    private static final String INSERTED_COLUMNS = "id, payment_id, ride_id, method, mode, status, amount_xof, reason,"
            + " manual_details, provider_reference, failure_reason, unconfirmed_reason, provider_answered,"
            + " requested_by_user_id, requested_by_role, created_at, completed_at";

    /** Colonnes lues : celles de la création, puis celles du suivi par le support, vides à la création. */
    private static final String COLUMNS = INSERTED_COLUMNS
            + ", support_check_required_at, outcome_recorded_by_user_id, outcome_recorded_by_role, outcome_comment";

    private static final String INSERT = "INSERT INTO fidju.payment_refunds (" + INSERTED_COLUMNS
            + ") VALUES (:id,"
            + " :paymentId, :rideId, :method, :mode, :status, :amountXof, :reason, :manualDetails, :providerReference,"
            + " :failureReason, :unconfirmedReason, :providerAnswered, :requestedByUserId, :requestedByRole,"
            + " :createdAt, :completedAt)";

    private static final String SELECT = "SELECT " + COLUMNS + " FROM fidju.payment_refunds";

    private static final String SAVE_OUTCOME = "UPDATE fidju.payment_refunds SET status = :status,"
            + " provider_reference = :providerReference, failure_reason = :failureReason,"
            + " unconfirmed_reason = :unconfirmedReason, provider_answered = :providerAnswered,"
            + " completed_at = :completedAt, outcome_recorded_by_user_id = :outcomeRecordedByUserId,"
            + " outcome_recorded_by_role = :outcomeRecordedByRole, outcome_comment = :outcomeComment"
            + " WHERE id = :id AND status IN ('PENDING', 'UNCONFIRMED')";

    private static final String INTERRUPT = "UPDATE fidju.payment_refunds SET status = 'UNCONFIRMED',"
            + " unconfirmed_reason = 'CALL_INTERRUPTED'"
            + " WHERE status = 'PENDING' AND NOT provider_answered RETURNING " + COLUMNS;

    private static final String MOVE_AMOUNTS = "UPDATE fidju.payments SET"
            + " refunded_amount_xof = refunded_amount_xof + :refunded,"
            + " pending_refund_amount_xof = pending_refund_amount_xof + :pending, revision = revision + 1"
            + " WHERE id = :id AND status = 'SUCCEEDED'";

    private static final String JOURNAL = "INSERT INTO fidju.payment_refund_journal (id, refund_id, payment_id,"
            + " ride_id, mode, status, amount_xof, reason, cause, actor_user_id, actor_role, occurred_at)"
            + " VALUES (:id, :refundId, :paymentId, :rideId, :mode, :status, :amountXof, :reason, :cause,"
            + " :actorUserId, :actorRole, :occurredAt)";

    private static final String JOURNAL_OUTCOME = "INSERT INTO fidju.payment_refund_journal (id, refund_id,"
            + " payment_id, ride_id, mode, status, amount_xof, cause, actor_user_id, actor_role, occurred_at,"
            + " provider_reference, outcome_comment, previous_unconfirmed_reason)"
            + " VALUES (:id, :refundId, :paymentId, :rideId, :mode, :status, :amountXof, :cause, :actorUserId,"
            + " :actorRole, :occurredAt, :providerReference, :outcomeComment, :previousUnconfirmedReason)";

    private static final String SUCCEEDED_OF_RIDE = SELECT
            + " WHERE ride_id = :rideId AND status = 'SUCCEEDED' ORDER BY completed_at, id";

    private final NamedParameterJdbcTemplate jdbc;

    RefundStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void insert(StoredRefund refund) {
        jdbc.update(INSERT, values(refund)
                .addValue("paymentId", refund.paymentId(), Types.OTHER)
                .addValue("rideId", refund.rideId(), Types.OTHER)
                .addValue("method", refund.method().name())
                .addValue("mode", refund.mode().name())
                .addValue("amountXof", refund.amountXof())
                .addValue("reason", refund.reason())
                .addValue("manualDetails", refund.manualDetails(), Types.VARCHAR)
                .addValue("requestedByUserId", refund.requestedByUserId(), Types.OTHER)
                .addValue("requestedByRole", refund.requestedByRole())
                .addValue("createdAt", utc(refund.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE));
    }

    /** Écrit l'issue d'un remboursement encore en attente ou à vérifier, lu sous le verrou de sa course. */
    void saveOutcome(StoredRefund refund) {
        if (jdbc.update(SAVE_OUTCOME, values(refund)) != 1) {
            throw new IllegalStateException("Remboursement " + refund.id() + " non mis à jour.");
        }
    }

    /** Passe à {@code UNCONFIRMED} les demandes dont l'appel au fournisseur n'a pas abouti, et les rend. */
    List<StoredRefund> interruptUnanswered() {
        return jdbc.query(INTERRUPT, new MapSqlParameterSource(), (row, index) -> refund(row));
    }

    /**
     * Ajoute aux cumuls du paiement réussi et avance sa révision de 1.
     *
     * @param refundedDelta ajouté au montant remboursé
     * @param pendingDelta ajouté au montant réservé, négatif pour une levée
     */
    void moveAmounts(UUID paymentId, long refundedDelta, long pendingDelta) {
        int updated = jdbc.update(MOVE_AMOUNTS, new MapSqlParameterSource()
                .addValue("id", paymentId, Types.OTHER)
                .addValue("refunded", refundedDelta)
                .addValue("pending", pendingDelta));
        if (updated != 1) {
            throw new IllegalStateException("Paiement " + paymentId + " non mis à jour.");
        }
    }

    /**
     * Écrit une ligne du journal d'audit.
     *
     * @param reason motif, à la création seulement
     * @param actorUserId auteur, {@code null} pour une action du système
     */
    void journal(
            UUID id, StoredRefund refund, String reason, UUID actorUserId, String actorRole, Instant occurredAt) {
        String cause = refund.unconfirmedReason() != null
                ? refund.unconfirmedReason().name()
                : name(refund.failureReason());
        jdbc.update(JOURNAL, new MapSqlParameterSource()
                .addValue("id", id, Types.OTHER)
                .addValue("refundId", refund.id(), Types.OTHER)
                .addValue("paymentId", refund.paymentId(), Types.OTHER)
                .addValue("rideId", refund.rideId(), Types.OTHER)
                .addValue("mode", refund.mode().name())
                .addValue("status", refund.status().name())
                .addValue("amountXof", refund.amountXof())
                .addValue("reason", reason, Types.VARCHAR)
                .addValue("cause", cause, Types.VARCHAR)
                .addValue("actorUserId", actorUserId, Types.OTHER)
                .addValue("actorRole", actorRole, Types.VARCHAR)
                .addValue("occurredAt", utc(occurredAt), Types.TIMESTAMP_WITH_TIMEZONE));
    }

    /**
     * Écrit la ligne du journal d'audit d'une issue notée par le support : auteur, issue, référence chez Wave,
     * commentaire et dernière cause « à vérifier ».
     */
    void journalOutcome(UUID id, StoredRefund refund, RefundUnconfirmedReason previous) {
        jdbc.update(JOURNAL_OUTCOME, new MapSqlParameterSource()
                .addValue("id", id, Types.OTHER)
                .addValue("refundId", refund.id(), Types.OTHER)
                .addValue("paymentId", refund.paymentId(), Types.OTHER)
                .addValue("rideId", refund.rideId(), Types.OTHER)
                .addValue("mode", refund.mode().name())
                .addValue("status", refund.status().name())
                .addValue("amountXof", refund.amountXof())
                .addValue("cause", name(refund.failureReason()), Types.VARCHAR)
                .addValue("actorUserId", refund.outcomeRecordedByUserId(), Types.OTHER)
                .addValue("actorRole", refund.outcomeRecordedByRole())
                .addValue("occurredAt", utc(refund.completedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("providerReference", refund.providerReference(), Types.VARCHAR)
                .addValue("outcomeComment", refund.outcomeComment())
                .addValue("previousUnconfirmedReason", previous.name()));
    }

    Optional<StoredRefund> findById(UUID id) {
        return jdbc
                .query(
                        SELECT + " WHERE id = :id",
                        new MapSqlParameterSource().addValue("id", id, Types.OTHER),
                        (row, index) -> refund(row))
                .stream()
                .findFirst();
    }

    /** Remboursements réussis de la course, par date de remboursement croissante (reçu). */
    List<StoredRefund> findSucceededOfRide(UUID rideId) {
        return jdbc.query(
                SUCCEEDED_OF_RIDE,
                new MapSqlParameterSource().addValue("rideId", rideId, Types.OTHER),
                (row, index) -> refund(row));
    }

    /** Page des remboursements, du plus récent au plus ancien ; chaque filtre {@code null} est ignoré. */
    List<StoredRefund> find(
            UUID rideId, RefundStatus status, Instant from, Instant to, RefundCursor.Position after, int limit) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE true");
        MapSqlParameterSource parameters = new MapSqlParameterSource("limit", limit);
        if (rideId != null) {
            sql.append(" AND ride_id = :rideId");
            parameters.addValue("rideId", rideId, Types.OTHER);
        }
        if (status != null) {
            sql.append(" AND status = :status");
            parameters.addValue("status", status.name());
        }
        if (from != null) {
            sql.append(" AND created_at >= :from");
            parameters.addValue("from", utc(from), Types.TIMESTAMP_WITH_TIMEZONE);
        }
        if (to != null) {
            sql.append(" AND created_at < :to");
            parameters.addValue("to", utc(to), Types.TIMESTAMP_WITH_TIMEZONE);
        }
        if (after != null) {
            sql.append(" AND (created_at, id) < (:afterAt, :afterId)");
            parameters.addValue("afterAt", utc(after.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                    .addValue("afterId", after.refundId(), Types.OTHER);
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limit");
        return jdbc.query(sql.toString(), parameters, (row, index) -> refund(row));
    }

    /** Identifiant et colonnes de l'issue. */
    private static MapSqlParameterSource values(StoredRefund refund) {
        return new MapSqlParameterSource()
                .addValue("id", refund.id(), Types.OTHER)
                .addValue("status", refund.status().name())
                .addValue("providerReference", refund.providerReference(), Types.VARCHAR)
                .addValue("failureReason", name(refund.failureReason()), Types.VARCHAR)
                .addValue(
                        "unconfirmedReason",
                        refund.unconfirmedReason() == null ? null : refund.unconfirmedReason().name(),
                        Types.VARCHAR)
                .addValue("providerAnswered", refund.providerAnswered())
                .addValue("completedAt", utc(refund.completedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("outcomeRecordedByUserId", refund.outcomeRecordedByUserId(), Types.OTHER)
                .addValue("outcomeRecordedByRole", refund.outcomeRecordedByRole(), Types.VARCHAR)
                .addValue("outcomeComment", refund.outcomeComment(), Types.VARCHAR);
    }

    private static StoredRefund refund(ResultSet row) throws SQLException {
        String unconfirmed = row.getString("unconfirmed_reason");
        String failure = row.getString("failure_reason");
        OffsetDateTime completed = row.getObject("completed_at", OffsetDateTime.class);
        OffsetDateTime supportCheck = row.getObject("support_check_required_at", OffsetDateTime.class);
        return new StoredRefund(
                row.getObject("id", UUID.class),
                row.getObject("payment_id", UUID.class),
                row.getObject("ride_id", UUID.class),
                PaymentMethod.valueOf(row.getString("method")),
                RefundMode.valueOf(row.getString("mode")),
                RefundStatus.valueOf(row.getString("status")),
                row.getLong("amount_xof"),
                row.getString("reason"),
                row.getString("manual_details"),
                row.getString("provider_reference"),
                failure == null ? null : RefundFailureReason.valueOf(failure),
                unconfirmed == null ? null : RefundUnconfirmedReason.valueOf(unconfirmed),
                row.getBoolean("provider_answered"),
                row.getObject("requested_by_user_id", UUID.class),
                row.getString("requested_by_role"),
                row.getObject("created_at", OffsetDateTime.class).toInstant(),
                completed == null ? null : completed.toInstant(),
                supportCheck == null ? null : supportCheck.toInstant(),
                row.getObject("outcome_recorded_by_user_id", UUID.class),
                row.getString("outcome_recorded_by_role"),
                row.getString("outcome_comment"));
    }

    private static String name(RefundFailureReason reason) {
        return reason == null ? null : reason.name();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
