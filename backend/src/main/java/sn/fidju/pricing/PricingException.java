package sn.fidju.pricing;

import java.util.Objects;

/**
 * Requête refusée par le module, avec son code du contrat : {@code 400 VALIDATION_ERROR} et le champ en cause, ou un
 * refus métier ({@code 422 OUTSIDE_SERVICE_AREA}, {@code 422 PROMO_CODE_INVALID}…). Le message est un texte fixe en
 * français, destiné au champ {@code detail} de la réponse d'erreur ; il ne recopie aucune valeur reçue.
 */
class PricingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final PricingErrorCode code;
    private final String field;

    private PricingException(PricingErrorCode code, String field, String detail) {
        super(detail);
        this.code = Objects.requireNonNull(code, "code");
        this.field = field;
    }

    static PricingException invalid(String field, String detail) {
        return new PricingException(PricingErrorCode.VALIDATION_ERROR, field, detail);
    }

    /** Refus métier, sans champ en cause. */
    static PricingException rejected(PricingErrorCode code, String detail) {
        return new PricingException(code, null, detail);
    }

    PricingErrorCode code() {
        return code;
    }

    /** Champ en cause, ou {@code null}. */
    String field() {
        return field;
    }
}
