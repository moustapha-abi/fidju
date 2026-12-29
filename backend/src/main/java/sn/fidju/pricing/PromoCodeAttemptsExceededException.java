package sn.fidju.pricing;

import java.time.Duration;

/**
 * Limite d'essais de code promotionnel atteinte ({@code 429 RATE_LIMITED}). Distincte de {@link PricingException} : elle
 * annule la transaction et n'est jamais mémorisée avec la clé d'idempotence (section « Idempotence » du contrat).
 */
class PromoCodeAttemptsExceededException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    static final String DETAIL = "Trop d'essais de code promotionnel : réessayer plus tard.";

    private final long retryAfterSeconds;

    /** @param remaining temps avant qu'un essai redevienne possible, arrondi à la seconde supérieure */
    PromoCodeAttemptsExceededException(Duration remaining) {
        super(DETAIL);
        this.retryAfterSeconds = Math.max(1, (Math.max(0, remaining.toMillis()) + 999) / 1000);
    }

    long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
