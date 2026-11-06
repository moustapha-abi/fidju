package sn.fidju.payment;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import sn.fidju.driver.ShiftCollections;

/**
 * Dépôt interne des paiements (table {@code payments}, migration V21), en SQL direct dans la transaction en cours.
 * Toutes les valeurs passent en paramètres liés ; aucun motif d'écart n'est journalisé.
 */
@Repository
class PaymentRepository {

    private static final String INSERT = "INSERT INTO fidju.payments"
            + " (id, ride_id, shift_id, method, status, revision, amount_xof, announced_price_xof, amount_due_xof,"
            + " discrepancy_reason, recorded_by_user_id, recorded_by_role, occurred_at, created_at, completed_at)"
            + " VALUES (:id, :rideId, :shiftId, :method, :status, :revision, :amountXof, :announcedPriceXof,"
            + " :amountDueXof, :discrepancyReason, :recordedByUserId, :recordedByRole, :occurredAt, :createdAt,"
            + " :completedAt)";

    private static final String SHIFT_PAYMENTS = "SELECT method, status, amount_xof, amount_due_xof"
            + " FROM fidju.payments WHERE shift_id = :shiftId";

    private static final String SHIFT_CASH_PAYMENTS = "SELECT id, ride_id, completed_at, amount_due_xof, amount_xof,"
            + " discrepancy_reason FROM fidju.payments"
            + " WHERE shift_id = :shiftId AND method = 'CASH' AND status = 'SUCCEEDED'";

    private static final String AFTER_POSITION = " AND (completed_at, id) > (:afterAt, :afterId)";

    private static final String CASH_ORDER = " ORDER BY completed_at, id LIMIT :limit";

    private final NamedParameterJdbcTemplate jdbc;

    PaymentRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void insert(StoredPayment payment) {
        jdbc.update(INSERT, new MapSqlParameterSource()
                .addValue("id", payment.id())
                .addValue("rideId", payment.rideId())
                .addValue("shiftId", payment.shiftId(), Types.OTHER)
                .addValue("method", payment.method().name())
                .addValue("status", payment.status().name())
                .addValue("revision", payment.revision())
                .addValue("amountXof", payment.amountXof())
                .addValue("announcedPriceXof", payment.announcedPriceXof())
                .addValue("amountDueXof", payment.amountDueXof())
                .addValue("discrepancyReason", payment.discrepancyReason(), Types.VARCHAR)
                .addValue("recordedByUserId", payment.recordedByUserId(), Types.OTHER)
                .addValue("recordedByRole", payment.recordedByRole(), Types.VARCHAR)
                .addValue("occurredAt", utc(payment.occurredAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("createdAt", utc(payment.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("completedAt", utc(payment.completedAt()), Types.TIMESTAMP_WITH_TIMEZONE));
    }

    /**
     * Paiements des courses du service (index {@code payments_shift_idx}), réduits au moyen, au statut et aux montants,
     * lus dans la transaction en cours. Le motif d'écart n'est pas lu.
     */
    List<ShiftPaymentLine> findOfShift(UUID shiftId) {
        return jdbc.query(
                SHIFT_PAYMENTS,
                new MapSqlParameterSource().addValue("shiftId", shiftId, Types.OTHER),
                (row, index) -> new ShiftPaymentLine(
                        PaymentMethod.valueOf(row.getString("method")),
                        PaymentStatus.valueOf(row.getString("status")),
                        row.getLong("amount_xof"),
                        row.getLong("amount_due_xof")));
    }

    /**
     * Encaissements en espèces réussis des courses du service (index {@code payments_shift_idx}), par heure de réussite
     * puis identifiant croissants, après la position donnée, lus dans la transaction en cours. Le motif d'écart est lu
     * pour être rendu, jamais journalisé.
     */
    List<ShiftCollections.CashPaymentLine> findCashOfShift(
            UUID shiftId, ShiftCollections.CashPaymentPosition after, int limit) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("shiftId", shiftId, Types.OTHER)
                .addValue("limit", limit);
        String sql = SHIFT_CASH_PAYMENTS;
        if (after != null) {
            sql += AFTER_POSITION;
            parameters.addValue("afterAt", utc(after.collectedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                    .addValue("afterId", after.paymentId(), Types.OTHER);
        }
        return jdbc.query(
                sql + CASH_ORDER,
                parameters,
                (row, index) -> new ShiftCollections.CashPaymentLine(
                        row.getObject("id", UUID.class),
                        row.getObject("ride_id", UUID.class),
                        row.getObject("completed_at", OffsetDateTime.class).toInstant(),
                        row.getLong("amount_due_xof"),
                        row.getLong("amount_xof"),
                        row.getString("discrepancy_reason")));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
