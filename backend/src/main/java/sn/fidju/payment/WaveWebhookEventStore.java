package sn.fidju.payment;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Événements Wave déjà reçus (table {@code payment_wave_webhook_events}, V66), dans la transaction en cours. */
@Repository
class WaveWebhookEventStore {

    /** Suite donnée à un événement. */
    enum Outcome {
        SUCCEEDED,
        LATE_SUCCESS,
        FAILED,
        AMOUNT_MISMATCH,
        UNKNOWN_SESSION,
        IGNORED
    }

    private static final String INSERT = "INSERT INTO fidju.payment_wave_webhook_events"
            + " (event_id, event_type, session_id, transaction_id, amount_xof, outcome, received_at)"
            + " VALUES (:eventId, :type, :sessionId, :transactionId, :amountXof, 'RECEIVED', :receivedAt)"
            + " ON CONFLICT (event_id) DO NOTHING";

    private static final String CONCLUDE = "UPDATE fidju.payment_wave_webhook_events"
            + " SET outcome = :outcome, payment_id = :paymentId WHERE event_id = :eventId";

    private final NamedParameterJdbcTemplate jdbc;

    WaveWebhookEventStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Réserve l'identifiant de l'événement. Une réception simultanée du même événement attend la fin de la première :
     * validée, elle rend faux ; annulée, elle prend sa place.
     *
     * @return faux si l'événement a déjà été traité
     */
    boolean register(WaveWebhookEvent event, Instant receivedAt) {
        return jdbc.update(INSERT, new MapSqlParameterSource()
                        .addValue("eventId", event.id())
                        .addValue("type", event.type())
                        .addValue("sessionId", event.sessionId(), Types.VARCHAR)
                        .addValue("transactionId", event.transactionId(), Types.VARCHAR)
                        .addValue("amountXof", event.amountXof(), Types.BIGINT)
                        .addValue("receivedAt", receivedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE))
                == 1;
    }

    void conclude(String eventId, Outcome outcome, UUID paymentId) {
        jdbc.update(CONCLUDE, new MapSqlParameterSource()
                .addValue("eventId", eventId)
                .addValue("outcome", outcome.name())
                .addValue("paymentId", paymentId, Types.OTHER));
    }
}
