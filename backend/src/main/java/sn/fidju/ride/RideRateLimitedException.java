package sn.fidju.ride;

/**
 * Refus {@code 429 RATE_LIMITED}. À la différence des autres refus du module, il n'est jamais mémorisé avec la clé
 * d'idempotence (contrat, section « Idempotence ») : {@link RideIdempotency} le laisse passer.
 */
class RideRateLimitedException extends RideException {

    private static final long serialVersionUID = 1L;

    private final Long retryAfterSeconds;

    /** @param retryAfterSeconds délai avant de réessayer, ou {@code null} s'il est inconnu */
    RideRateLimitedException(String detail, Long retryAfterSeconds) {
        super(RideErrorCode.RATE_LIMITED, detail);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    Long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
