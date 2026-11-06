package sn.fidju.tracking;

/**
 * Refus d'une route des alertes, avec son code du contrat. Le message est un texte fixe en français, destiné au champ
 * {@code detail} de la réponse d'erreur ; il ne recopie aucune valeur reçue.
 */
class AlertException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Codes {@code ErrorCode} du contrat rendus par ces routes, avec leur statut HTTP et leur titre. */
    enum Code {
        /** 400 : paramètre invalide. */
        VALIDATION_ERROR(400, "Requête invalide"),
        /** 404 : alerte inconnue, ou d'un type que l'appelant ne peut pas voir. */
        RESOURCE_NOT_FOUND(404, "Ressource introuvable");

        private final int httpStatus;
        private final String title;

        Code(int httpStatus, String title) {
            this.httpStatus = httpStatus;
            this.title = title;
        }

        int httpStatus() {
            return httpStatus;
        }

        String title() {
            return title;
        }
    }

    static final String ALERT_NOT_FOUND = "Alerte inconnue.";

    private final Code code;
    private final String field;

    private AlertException(Code code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
    }

    static AlertException invalid(String field, String detail) {
        return new AlertException(Code.VALIDATION_ERROR, field, detail);
    }

    static AlertException notFound() {
        return new AlertException(Code.RESOURCE_NOT_FOUND, null, ALERT_NOT_FOUND);
    }

    Code code() {
        return code;
    }

    /** Paramètre en cause pour {@link Code#VALIDATION_ERROR}, sinon {@code null}. */
    String field() {
        return field;
    }
}
