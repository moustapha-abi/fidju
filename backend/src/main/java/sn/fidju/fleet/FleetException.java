package sn.fidju.fleet;

/**
 * Refus d'une opération du module, avec son code du contrat. Le message est un texte en français destiné au champ
 * {@code detail} d'une réponse d'erreur ; il ne contient aucune donnée personnelle.
 */
public class FleetException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final FleetErrorCode code;
    private final String field;

    FleetException(FleetErrorCode code, String detail) {
        this(code, null, detail);
    }

    FleetException(FleetErrorCode code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
    }

    static FleetException invalid(String field, String detail) {
        return new FleetException(FleetErrorCode.VALIDATION_ERROR, field, detail);
    }

    public FleetErrorCode code() {
        return code;
    }

    /** Champ en cause pour {@link FleetErrorCode#VALIDATION_ERROR}, sinon {@code null}. */
    public String field() {
        return field;
    }
}
