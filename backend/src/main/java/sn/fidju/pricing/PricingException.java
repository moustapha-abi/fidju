package sn.fidju.pricing;

/**
 * Requête refusée par le module : {@code 400 VALIDATION_ERROR} du contrat, avec le champ en cause. Le message est un
 * texte fixe en français, destiné au champ {@code detail} de la réponse d'erreur ; il ne recopie aucune valeur reçue.
 */
class PricingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String field;

    private PricingException(String field, String detail) {
        super(detail);
        this.field = field;
    }

    static PricingException invalid(String field, String detail) {
        return new PricingException(field, detail);
    }

    /** Champ en cause, ou {@code null}. */
    String field() {
        return field;
    }
}
