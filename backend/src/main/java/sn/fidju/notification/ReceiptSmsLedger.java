package sn.fidju.notification;

import java.sql.Types;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Un SMS au plus par demande d'envoi d'un reçu (table {@code receipt_sms_notifications}, V71), sur le modèle de
 * {@link SmsFallbackLedger} : réservation validée dans sa propre transaction avant l'appel à la passerelle.
 */
@Repository
class ReceiptSmsLedger {

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final TransactionTemplate ownTransaction;

    ReceiptSmsLedger(NamedParameterJdbcTemplate jdbc, Clock clock, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** @return vrai si l'envoi de cette demande est réservé maintenant, faux s'il l'était déjà */
    boolean reserve(UUID dispatchId) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("dispatchId", dispatchId)
                .addValue(
                        "now",
                        clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE);
        Boolean reserved = ownTransaction.execute(tx -> jdbc.update(
                        "INSERT INTO fidju.receipt_sms_notifications (dispatch_id, created_at)"
                                + " VALUES (:dispatchId, :now) ON CONFLICT (dispatch_id) DO NOTHING",
                        parameters)
                > 0);
        return Boolean.TRUE.equals(reserved);
    }
}
