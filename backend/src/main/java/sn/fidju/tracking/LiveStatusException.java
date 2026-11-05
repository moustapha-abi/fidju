package sn.fidju.tracking;

/**
 * Refus d'une lecture de la vue « Flotte en direct », avec son code du contrat. Le message est un texte fixe en
 * français, destiné au champ {@code detail} de la réponse d'erreur ; il ne recopie aucune valeur reçue.
 */
class LiveStatusException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Codes {@code ErrorCode} du contrat rendus par ces routes, avec leur statut HTTP et leur titre. */
    enum Code {
        /** 400 : paramètre {@code cursor} ou {@code limit} invalide. */
        VALIDATION_ERROR(400, "Requête invalide"),
        /** 404 : véhicule inconnu. */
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

    static final String VEHICLE_NOT_FOUND = "Véhicule inconnu.";

    private final Code code;
    private final String field;

    private LiveStatusException(Code code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
    }

    static LiveStatusException invalid(String field, String detail) {
        return new LiveStatusException(Code.VALIDATION_ERROR, field, detail);
    }

    static LiveStatusException vehicleNotFound() {
        return new LiveStatusException(Code.RESOURCE_NOT_FOUND, null, VEHICLE_NOT_FOUND);
    }

    Code code() {
        return code;
    }

    /** Paramètre en cause pour {@link Code#VALIDATION_ERROR}, sinon {@code null}. */
    String field() {
        return field;
    }
}
