package sn.fidju.payment;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Accès à la table {@code payment_receipt_sms_dispatches} (V71), dans la transaction en cours. */
@Repository
class PaymentReceiptSmsStore {

    private static final String INSERT = "INSERT INTO fidju.payment_receipt_sms_dispatches"
            + " (id, ride_id, receipt_id, trigger_kind, requested_at)"
            + " VALUES (:id, :rideId, :receiptId, :trigger, :requestedAt)";

    /** Verrou consultatif de la course jusqu'à la fin de la transaction : deux demandes se comptent l'une l'autre. */
    private static final String LOCK = "SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))::text";

    private final NamedParameterJdbcTemplate jdbc;

    PaymentReceiptSmsStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void lockRide(UUID rideId) {
        jdbc.queryForObject(LOCK, Map.of("key", "payment-receipt-sms:" + rideId), String.class);
    }

    int countRequests(UUID rideId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.payment_receipt_sms_dispatches"
                        + " WHERE ride_id = :rideId AND trigger_kind = 'REQUEST'",
                Map.of("rideId", rideId),
                Integer.class);
    }

    void insertRequest(UUID id, UUID rideId, UUID receiptId, Instant at) {
        jdbc.update(INSERT, parameters(id, rideId, receiptId, "REQUEST", at));
    }

    /** @return faux si la course a déjà son envoi automatique */
    boolean insertAutomatic(UUID id, UUID rideId, UUID receiptId, Instant at) {
        return jdbc.update(
                        INSERT + " ON CONFLICT (ride_id) WHERE trigger_kind = 'AUTOMATIC' DO NOTHING",
                        parameters(id, rideId, receiptId, "AUTOMATIC", at))
                > 0;
    }

    private static MapSqlParameterSource parameters(
            UUID id, UUID rideId, UUID receiptId, String trigger, Instant at) {
        return new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("rideId", rideId)
                .addValue("receiptId", receiptId)
                .addValue("trigger", trigger)
                .addValue("requestedAt", at.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
    }
}
