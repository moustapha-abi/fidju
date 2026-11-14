package sn.fidju.payment;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowCallbackHandler;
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

    /**
     * Dernière tentative de paiement de chacune des courses données (index {@code payments_ride_idx}) : la plus récente
     * par heure de réception, puis par identifiant (UUID v7, croissant dans le temps).
     */
    private static final String LAST_PAYMENTS_OF_RIDES = "SELECT DISTINCT ON (ride_id) id, ride_id, shift_id, method,"
            + " status, revision, amount_xof, announced_price_xof, amount_due_xof, discrepancy_reason,"
            + " recorded_by_user_id, recorded_by_role, occurred_at, created_at, completed_at FROM fidju.payments"
            + " WHERE ride_id IN (:rideIds) ORDER BY ride_id, created_at DESC, id DESC";

    private static final String PAYMENT_COLUMNS = "id, ride_id, shift_id, method, status, revision, amount_xof,"
            + " announced_price_xof, amount_due_xof, discrepancy_reason, recorded_by_user_id, recorded_by_role,"
            + " occurred_at, created_at, completed_at";

    private static final String PAYMENT_BY_ID = "SELECT " + PAYMENT_COLUMNS + " FROM fidju.payments WHERE id = :id";

    /** Tentatives d'une course (index {@code payments_ride_idx}), par heure de réception puis identifiant croissants. */
    private static final String PAYMENTS_OF_RIDE =
            "SELECT " + PAYMENT_COLUMNS + " FROM fidju.payments WHERE ride_id = :rideId";

    private static final String AFTER_RIDE_POSITION = " AND (created_at, id) > (:afterAt, :afterId)";

    private static final String RIDE_ORDER = " ORDER BY created_at, id LIMIT :limit";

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

    /**
     * Dernière tentative de paiement de chacune des courses données ({@code UnpaidRide.lastPayment}), lue dans la
     * transaction en cours ; une course sans paiement n'a pas d'entrée. Le motif d'écart est lu pour être rendu selon le
     * lecteur, jamais journalisé.
     */
    Map<UUID, StoredPayment> findLastOfRides(Collection<UUID> rideIds) {
        if (rideIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, StoredPayment> last = new HashMap<>();
        jdbc.query(
                LAST_PAYMENTS_OF_RIDES,
                new MapSqlParameterSource("rideIds", List.copyOf(rideIds)),
                (RowCallbackHandler) row -> {
                    StoredPayment payment = payment(row);
                    last.put(payment.rideId(), payment);
                });
        return Map.copyOf(last);
    }

    /**
     * Paiement d'identifiant donné, lu dans la transaction en cours ; vide s'il n'existe pas. Le motif d'écart est lu
     * pour être rendu selon le lecteur, jamais journalisé.
     */
    Optional<StoredPayment> findById(UUID id) {
        return jdbc
                .query(
                        PAYMENT_BY_ID,
                        new MapSqlParameterSource().addValue("id", id, Types.OTHER),
                        (row, index) -> payment(row))
                .stream()
                .findFirst();
    }

    /**
     * Tentatives de paiement d'une course (index {@code payments_ride_idx}), par heure de réception puis identifiant
     * croissants, strictement après la position donnée, lues dans la transaction en cours. Le motif d'écart est lu pour
     * être rendu selon le lecteur, jamais journalisé.
     *
     * @param after position de la dernière tentative déjà lue, ou {@code null} pour commencer au début
     */
    List<StoredPayment> findOfRide(UUID rideId, PaymentPosition after, int limit) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("rideId", rideId, Types.OTHER)
                .addValue("limit", limit);
        String sql = PAYMENTS_OF_RIDE;
        if (after != null) {
            sql += AFTER_RIDE_POSITION;
            parameters.addValue("afterAt", utc(after.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                    .addValue("afterId", after.paymentId(), Types.OTHER);
        }
        return jdbc.query(sql + RIDE_ORDER, parameters, (row, index) -> payment(row));
    }

    /** Position d'une tentative dans la liste d'une course : heure de réception et identifiant. */
    record PaymentPosition(Instant createdAt, UUID paymentId) {}

    private static StoredPayment payment(ResultSet row) throws SQLException {
        return new StoredPayment(
                row.getObject("id", UUID.class),
                row.getObject("ride_id", UUID.class),
                row.getObject("shift_id", UUID.class),
                PaymentMethod.valueOf(row.getString("method")),
                PaymentStatus.valueOf(row.getString("status")),
                row.getLong("revision"),
                row.getLong("amount_xof"),
                row.getLong("announced_price_xof"),
                row.getLong("amount_due_xof"),
                row.getString("discrepancy_reason"),
                row.getObject("recorded_by_user_id", UUID.class),
                row.getString("recorded_by_role"),
                instant(row.getObject("occurred_at", OffsetDateTime.class)),
                instant(row.getObject("created_at", OffsetDateTime.class)),
                instant(row.getObject("completed_at", OffsetDateTime.class)));
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
