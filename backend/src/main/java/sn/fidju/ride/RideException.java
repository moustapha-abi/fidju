package sn.fidju.ride;

/**
 * Refus d'une opération du module, avec son code du contrat. Le message est un texte fixe en français destiné au champ
 * {@code detail} d'une réponse d'erreur ; il ne contient aucune donnée personnelle, aucune coordonnée ni valeur reçue.
 */
class RideException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final RideErrorCode code;
    private final String field;

    RideException(RideErrorCode code, String detail) {
        this(code, null, detail);
    }

    RideException(RideErrorCode code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
    }

    static RideException invalid(String field, String detail) {
        return new RideException(RideErrorCode.VALIDATION_ERROR, field, detail);
    }

    static RideException notFound() {
        return new RideException(RideErrorCode.RESOURCE_NOT_FOUND, "Course inconnue.");
    }

    RideErrorCode code() {
        return code;
    }

    /** Champ en cause pour {@link RideErrorCode#VALIDATION_ERROR}, sinon {@code null}. */
    String field() {
        return field;
    }
}
