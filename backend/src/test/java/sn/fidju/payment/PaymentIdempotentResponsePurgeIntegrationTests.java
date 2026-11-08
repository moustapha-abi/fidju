package sn.fidju.payment;

import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import sn.fidju.IdempotentResponsePurgeContract;
import sn.fidju.shared.IdempotentResponsePurge;

/**
 * Purge des réponses mémorisées du module ({@code payment_idempotent_requests}, 30 jours), sur la vraie base : voir
 * {@link IdempotentResponsePurgeContract}.
 */
class PaymentIdempotentResponsePurgeIntegrationTests extends IdempotentResponsePurgeContract {

    @Autowired
    private PaymentIdempotentResponsePurge purge;

    @Autowired
    private PaymentIdempotentResponseProperties properties;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Override
    protected String table() {
        return "payment_idempotent_requests";
    }

    @Override
    protected Duration expectedDefaultRetention() {
        return Duration.ofDays(30);
    }

    @Override
    protected IdempotentResponsePurge runningPurge() {
        return purge.delegate();
    }

    @Override
    protected int purgeAt(Clock clock) {
        return new PaymentIdempotentResponsePurge(namedJdbc, properties, clock).purge();
    }
}
