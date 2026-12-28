package sn.fidju.payment;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Accès à la table {@code payment_receipts} (V61), dans la transaction en cours. Interne au module. */
@Repository
class PaymentReceiptStore {

    private static final String INSERT = "INSERT INTO fidju.payment_receipts"
            + " (id, ride_id, payment_id, payment_method, announced_price_xof, discount_xof, amount_paid_xof,"
            + " paid_at, issued_at)"
            + " VALUES (:id, :rideId, :paymentId, :method, :announcedPriceXof, :discountXof, :amountPaidXof,"
            + " :paidAt, :issuedAt)"
            + " ON CONFLICT (ride_id) DO NOTHING";

    private static final String BY_RIDE = "SELECT id, ride_id, payment_id, payment_method, announced_price_xof,"
            + " discount_xof, amount_paid_xof, paid_at, issued_at FROM fidju.payment_receipts WHERE ride_id = :rideId";

    private final NamedParameterJdbcTemplate jdbc;

    PaymentReceiptStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<StoredReceipt> findByRide(UUID rideId) {
        return jdbc.query(BY_RIDE, Map.of("rideId", rideId), (rs, row) -> receipt(rs)).stream()
                .findFirst();
    }

    /**
     * Enregistre le reçu, sauf si la course en a déjà un : le premier enregistré reste. Une insertion concurrente non
     * validée est attendue ; la lecture qui suit voit alors son reçu.
     */
    void insertIfAbsent(StoredReceipt receipt) {
        jdbc.update(INSERT, new MapSqlParameterSource()
                .addValue("id", receipt.receiptId())
                .addValue("rideId", receipt.rideId())
                .addValue("paymentId", receipt.paymentId(), Types.OTHER)
                .addValue("method", receipt.method().name())
                .addValue("announcedPriceXof", receipt.announcedPriceXof())
                .addValue("discountXof", receipt.discountXof())
                .addValue("amountPaidXof", receipt.amountPaidXof())
                .addValue("paidAt", utc(receipt.paidAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("issuedAt", utc(receipt.issuedAt()), Types.TIMESTAMP_WITH_TIMEZONE));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static StoredReceipt receipt(ResultSet rs) throws SQLException {
        return new StoredReceipt(
                rs.getObject("id", UUID.class),
                rs.getObject("ride_id", UUID.class),
                rs.getObject("payment_id", UUID.class),
                PaymentMethod.valueOf(rs.getString("payment_method")),
                rs.getLong("announced_price_xof"),
                rs.getLong("discount_xof"),
                rs.getLong("amount_paid_xof"),
                rs.getObject("paid_at", OffsetDateTime.class).toInstant(),
                rs.getObject("issued_at", OffsetDateTime.class).toInstant());
    }
}
