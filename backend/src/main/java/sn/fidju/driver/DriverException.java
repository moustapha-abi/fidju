package sn.fidju.driver;

/**
 * Refus d'une opération du module, avec son code du contrat. Le message est un texte fixe en français destiné au champ
 * {@code detail} d'une réponse d'erreur ; il ne contient aucune donnée personnelle ni valeur reçue.
 */
class DriverException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final DriverErrorCode code;
    private final String field;

    DriverException(DriverErrorCode code, String detail) {
        this(code, null, detail);
    }

    DriverException(DriverErrorCode code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
    }

    static DriverException invalid(String field, String detail) {
        return new DriverException(DriverErrorCode.VALIDATION_ERROR, field, detail);
    }

    DriverErrorCode code() {
        return code;
    }

    /** Champ en cause pour {@link DriverErrorCode#VALIDATION_ERROR}, sinon {@code null}. */
    String field() {
        return field;
    }
}
