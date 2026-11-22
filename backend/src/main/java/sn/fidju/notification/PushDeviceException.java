package sn.fidju.notification;

/**
 * Refus d'une opération sur les jetons push, avec son code du contrat. Le message est un texte fixe en français destiné
 * au champ {@code detail} d'une réponse d'erreur ; il ne contient jamais le jeton ni aucune valeur reçue.
 */
class PushDeviceException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final PushDeviceErrorCode code;
    private final String field;

    PushDeviceException(PushDeviceErrorCode code, String detail) {
        this(code, null, detail);
    }

    PushDeviceException(PushDeviceErrorCode code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
    }

    static PushDeviceException invalid(String field, String detail) {
        return new PushDeviceException(PushDeviceErrorCode.VALIDATION_ERROR, field, detail);
    }

    PushDeviceErrorCode code() {
        return code;
    }

    /** Champ en cause pour {@link PushDeviceErrorCode#VALIDATION_ERROR}, sinon {@code null}. */
    String field() {
        return field;
    }
}
