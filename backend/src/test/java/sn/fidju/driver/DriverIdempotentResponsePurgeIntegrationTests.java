package sn.fidju.driver;

import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import sn.fidju.IdempotentResponsePurgeContract;
import sn.fidju.shared.IdempotentResponsePurge;

/**
 * Purge des réponses mémorisées du module ({@code driver_idempotent_requests}, 30 jours), sur la vraie base : voir
 * {@link IdempotentResponsePurgeContract}.
 */
class DriverIdempotentResponsePurgeIntegrationTests extends IdempotentResponsePurgeContract {

    @Autowired
    private DriverIdempotentResponsePurge purge;

    @Autowired
    private DriverIdempotentResponseProperties properties;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Override
    protected String table() {
        return "driver_idempotent_requests";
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
        return new DriverIdempotentResponsePurge(namedJdbc, properties, clock).purge();
    }
}
