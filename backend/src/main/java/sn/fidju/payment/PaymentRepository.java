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
            + " (id, ride_id, shift_id, method, channel, status, revision, amount_xof, announced_price_xof,"
            + " amount_due_xof, discrepancy_reason, recorded_by_user_id, recorded_by_role, occurred_at, vehicle_id,"
            + " vehicle_plate_number, vehicle_fleet_number, idempotency_key, created_at, completed_at, provider_reference,"
            + " checkout_url, expires_at)"
            + " VALUES (:id, :rideId, :shiftId, :method, :channel, :status, :revision, :amountXof, :announcedPriceXof,"
            + " :amountDueXof, :discrepancyReason, :recordedByUserId, :recordedByRole, :occurredAt, :vehicleId,"
            + " :vehiclePlateNumber, :vehicleFleetNumber, :idempotencyKey, :createdAt, :completedAt, :providerReference,"
            + " :checkoutUrl, :expiresAt)";

    private static final String SHIFT_PAYMENTS = "SELECT method, status, amount_xof, amount_due_xof"
            + " FROM fidju.payments WHERE shift_id = :shiftId";

    private static final String SHIFT_CASH_PAYMENTS = "SELECT id, ride_id, completed_at, amount_due_xof, amount_xof,"
            + " discrepancy_reason FROM fidju.payments"
            + " WHERE shift_id = :shiftId AND method = 'CASH' AND status = 'SUCCEEDED'";

    /**
     * Dernière tentative de paiement de chacune des courses données (index {@code payments_ride_idx}) : la plus récente
     * par heure de réception, puis par identifiant (UUID v7, croissant dans le temps).
     */
    private static final String PAYMENT_COLUMNS = "id, ride_id, shift_id, method, channel, status, revision, amount_xof,"
            + " announced_price_xof, amount_due_xof, discrepancy_reason, recorded_by_user_id, recorded_by_role,"
            + " occurred_at, vehicle_id, vehicle_plate_number, vehicle_fleet_number, idempotency_key, created_at,"
            + " completed_at, provider_reference, checkout_url, expires_at, failure_reason, refunded_amount_xof,"
            + " pending_refund_amount_xof";

    private static final String LAST_PAYMENTS_OF_RIDES = "SELECT DISTINCT ON (ride_id) " + PAYMENT_COLUMNS
            + " FROM fidju.payments WHERE ride_id IN (:rideIds) ORDER BY ride_id, created_at DESC, id DESC";

    private static final String LAST_MOBILE_PAYMENTS_OF_RIDES = "SELECT DISTINCT ON (ride_id) ride_id, method, channel,"
            + " status, expires_at"
            + " FROM fidju.payments WHERE ride_id IN (:rideIds) AND method <> 'CASH'"
            + " ORDER BY ride_id, created_at DESC, id DESC";

    /**
     * Paiements Wave en ligne en attente d'une course (index {@code payments_ride_pending_idx}), verrouillés jusqu'à la
     * fin de la transaction : seul un paiement {@code WAVE} de canal autre que la déclaration par le QR fixe peut l'être.
     */
    private static final String PENDING_WAVE_OF_RIDE = "SELECT " + PAYMENT_COLUMNS
            + " FROM fidju.payments WHERE ride_id = :rideId AND status = 'PENDING' AND method = 'WAVE'"
            + " ORDER BY created_at, id FOR UPDATE";

    private static final String CLOSE_PENDING = "UPDATE fidju.payments SET status = :status, checkout_url = NULL,"
            + " revision = revision + 1 WHERE id = :id AND status = 'PENDING'";

    private static final String ONLINE_WAVE_BY_REFERENCE = "SELECT " + PAYMENT_COLUMNS
            + " FROM fidju.payments WHERE provider_reference = :reference AND method = 'WAVE'"
            + " AND channel = 'ONLINE_CHECKOUT'";

    private static final String PROVIDER_RESULT = "UPDATE fidju.payments SET status = :status, revision = :revision,"
            + " completed_at = :completedAt, failure_reason = :failureReason, checkout_url = NULL"
            + " WHERE id = :id AND revision = :revision - 1";

    private static final String REQUIRE_RECONCILIATION =
            "UPDATE fidju.payments SET reconciliation_required_at = :at WHERE id = :id";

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
                .addValue("channel", payment.channel().name())
                .addValue("status", payment.status().name())
                .addValue("revision", payment.revision())
                .addValue("amountXof", payment.amountXof())
                .addValue("announcedPriceXof", payment.announcedPriceXof())
                .addValue("amountDueXof", payment.amountDueXof())
                .addValue("discrepancyReason", payment.discrepancyReason(), Types.VARCHAR)
                .addValue("recordedByUserId", payment.recordedByUserId(), Types.OTHER)
                .addValue("recordedByRole", payment.recordedByRole(), Types.VARCHAR)
                .addValue("occurredAt", utc(payment.occurredAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("vehicleId", payment.vehicleId(), Types.OTHER)
                .addValue("vehiclePlateNumber", payment.vehiclePlateNumber(), Types.VARCHAR)
                .addValue("vehicleFleetNumber", payment.vehicleFleetNumber(), Types.VARCHAR)
                .addValue("idempotencyKey", payment.idempotencyKey(), Types.OTHER)
                .addValue("createdAt", utc(payment.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("completedAt", utc(payment.completedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("providerReference", payment.providerReference(), Types.VARCHAR)
                .addValue("checkoutUrl", payment.checkoutUrl(), Types.VARCHAR)
                .addValue("expiresAt", utc(payment.expiresAt()), Types.TIMESTAMP_WITH_TIMEZONE));
    }

    /**
     * Annule les paiements Wave en ligne {@code PENDING} de la course, dans la transaction en cours : chacun passe à
     * {@code CANCELLED} et sa révision avance de 1 (ADR 0009, ADR 0082, décision 2). La course est déjà verrouillée par
     * l'appelant ; les lignes le sont aussi. Rien n'est annulé s'il n'y en a pas ({@code FAILED}, {@code CANCELLED},
     * {@code EXPIRED} ou jamais lancé).
     *
     * @return les paiements annulés, dans leur état après l'annulation, vide s'il n'y en avait aucun
     */
    List<StoredPayment> cancelPendingWaveOfRide(UUID rideId) {
        List<StoredPayment> pending = jdbc.query(
                PENDING_WAVE_OF_RIDE,
                new MapSqlParameterSource().addValue("rideId", rideId, Types.OTHER),
                (row, index) -> payment(row));
        List<StoredPayment> cancelled = new java.util.ArrayList<>(pending.size());
        for (StoredPayment payment : pending) {
            cancelled.add(close(payment.cancelled()));
        }
        return List.copyOf(cancelled);
    }

    /**
     * Paiement Wave en ligne {@code PENDING} de la course, verrouillé jusqu'à la fin de la transaction ; au plus un
     * (index {@code payments_online_pending_uq}, V63).
     */
    Optional<StoredPayment> findPendingOnlineOfRide(UUID rideId) {
        return jdbc
                .query(
                        PENDING_WAVE_OF_RIDE,
                        new MapSqlParameterSource().addValue("rideId", rideId, Types.OTHER),
                        (row, index) -> payment(row))
                .stream()
                .filter(payment -> payment.channel() == PaymentChannel.ONLINE_CHECKOUT)
                .findFirst();
    }

    /** Passe un paiement en attente, verrouillé par l'appelant, à {@code EXPIRED}. */
    StoredPayment expire(StoredPayment pending) {
        return close(pending.expired());
    }

    private StoredPayment close(StoredPayment closed) {
        int updated = jdbc.update(CLOSE_PENDING, new MapSqlParameterSource()
                .addValue("id", closed.id(), Types.OTHER)
                .addValue("status", closed.status().name()));
        if (updated != 1) {
            // Impossible : la ligne est verrouillée par cette transaction.
            throw new IllegalStateException("Paiement " + closed.id() + " non mis à jour.");
        }
        return closed;
    }

    /** Paiement Wave en ligne de la session donnée ; vide si la référence n'est pas connue. */
    Optional<StoredPayment> findOnlineWaveByReference(String reference) {
        return jdbc
                .query(
                        ONLINE_WAVE_BY_REFERENCE,
                        new MapSqlParameterSource("reference", reference),
                        (row, index) -> payment(row))
                .stream()
                .findFirst();
    }

    /** Écrit le résultat du fournisseur d'un paiement lu sous le verrou de sa course. */
    void saveProviderResult(StoredPayment payment) {
        int updated = jdbc.update(PROVIDER_RESULT, new MapSqlParameterSource()
                .addValue("id", payment.id(), Types.OTHER)
                .addValue("status", payment.status().name())
                .addValue("revision", payment.revision())
                .addValue("completedAt", utc(payment.completedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue(
                        "failureReason",
                        payment.failureReason() == null ? null : payment.failureReason().name(),
                        Types.VARCHAR));
        if (updated != 1) {
            throw new IllegalStateException("Paiement " + payment.id() + " non mis à jour.");
        }
    }

    /** Met le paiement en rapprochement pour le support. */
    void requireReconciliation(UUID paymentId, Instant at) {
        jdbc.update(REQUIRE_RECONCILIATION, new MapSqlParameterSource()
                .addValue("id", paymentId, Types.OTHER)
                .addValue("at", utc(at), Types.TIMESTAMP_WITH_TIMEZONE));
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
     * Dernier paiement mobile (moyen autre que {@code CASH}) de chacune des courses données, lu dans la transaction en
     * cours : le plus récent par heure de réception, puis par identifiant, comme {@link #findLastOfRides}. Une course
     * sans paiement mobile n'a pas d'entrée. Seuls le moyen, le canal, le statut et l'expiration de la session sont
     * lus.
     */
    Map<UUID, LastMobilePayment> findLastMobileOfRides(Collection<UUID> rideIds) {
        if (rideIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, LastMobilePayment> last = new HashMap<>();
        jdbc.query(
                LAST_MOBILE_PAYMENTS_OF_RIDES,
                new MapSqlParameterSource("rideIds", List.copyOf(rideIds)),
                (RowCallbackHandler) row -> {
                    PaymentMethod method = PaymentMethod.valueOf(row.getString("method"));
                    last.put(
                            row.getObject("ride_id", UUID.class),
                            new LastMobilePayment(
                                    method,
                                    channel(row, method),
                                    PaymentStatus.valueOf(row.getString("status")),
                                    instant(row.getObject("expires_at", OffsetDateTime.class))));
                });
        return Map.copyOf(last);
    }

    /**
     * Dernier paiement mobile d'une course.
     *
     * @param expiresAt expiration de la session d'un paiement en ligne, {@code null} pour tout autre canal
     */
    record LastMobilePayment(PaymentMethod method, PaymentChannel channel, PaymentStatus status, Instant expiresAt) {}

    /** Canal du paiement ; une ligne sans canal (antérieure à V53) prend celui de son moyen. */
    private static PaymentChannel channel(ResultSet row, PaymentMethod method) throws SQLException {
        String channel = row.getString("channel");
        return channel == null ? PaymentChannel.fallbackOf(method) : PaymentChannel.valueOf(channel);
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
        PaymentMethod method = PaymentMethod.valueOf(row.getString("method"));
        return new StoredPayment(
                row.getObject("id", UUID.class),
                row.getObject("ride_id", UUID.class),
                row.getObject("shift_id", UUID.class),
                method,
                channel(row, method),
                PaymentStatus.valueOf(row.getString("status")),
                row.getLong("revision"),
                row.getLong("amount_xof"),
                row.getLong("announced_price_xof"),
                row.getLong("amount_due_xof"),
                row.getString("discrepancy_reason"),
                row.getObject("recorded_by_user_id", UUID.class),
                row.getString("recorded_by_role"),
                instant(row.getObject("occurred_at", OffsetDateTime.class)),
                row.getObject("vehicle_id", UUID.class),
                row.getString("vehicle_plate_number"),
                row.getString("vehicle_fleet_number"),
                row.getObject("idempotency_key", UUID.class),
                instant(row.getObject("created_at", OffsetDateTime.class)),
                instant(row.getObject("completed_at", OffsetDateTime.class)),
                row.getString("provider_reference"),
                row.getString("checkout_url"),
                instant(row.getObject("expires_at", OffsetDateTime.class)),
                failureReason(row.getString("failure_reason")),
                row.getLong("refunded_amount_xof"),
                row.getLong("pending_refund_amount_xof"));
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static PaymentFailureReason failureReason(String value) {
        return value == null ? null : PaymentFailureReason.valueOf(value);
    }
}
