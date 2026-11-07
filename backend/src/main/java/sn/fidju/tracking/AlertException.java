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
        RESOURCE_NOT_FOUND(404, "Ressource introuvable"),
        /** 409 : alerte qui n'est plus {@code OPEN} ({@code acknowledgeAlert}). */
        ALERT_ALREADY_ACKNOWLEDGED(409, "Alerte déjà accusée"),
        /** 409 : requête de même clé d'idempotence en cours de traitement. */
        IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
        /** 422 : même clé d'idempotence, requête différente. */
        IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée");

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

    static final String ALREADY_ACKNOWLEDGED = "L'alerte a déjà été accusée.";

    static final String ALREADY_RESOLVED = "L'alerte est close : elle ne peut plus être accusée.";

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

    /**
     * {@code 409 ALERT_ALREADY_ACKNOWLEDGED} : l'alerte n'est plus {@code OPEN}. Une alerte close ({@code RESOLVED})
     * reçoit le même code, seul code du contrat pour une alerte qui ne peut plus être accusée, avec un {@code detail}
     * propre (choix noté comme question ouverte, voir {@link AlertService#acknowledge}).
     */
    static AlertException alreadyAcknowledged(AlertStatus status) {
        return new AlertException(
                Code.ALERT_ALREADY_ACKNOWLEDGED,
                null,
                status == AlertStatus.RESOLVED ? ALREADY_RESOLVED : ALREADY_ACKNOWLEDGED);
    }

    static AlertException requestInProgress() {
        return new AlertException(
                Code.IDEMPOTENCY_REQUEST_IN_PROGRESS,
                null,
                "Une requête de même clé d'idempotence est en cours de traitement : réessayer plus tard.");
    }

    static AlertException keyReused() {
        return new AlertException(
                Code.IDEMPOTENCY_KEY_REUSED, null, "Cette clé d'idempotence a déjà servi pour une autre requête.");
    }

    Code code() {
        return code;
    }

    /** Paramètre en cause pour {@link Code#VALIDATION_ERROR}, sinon {@code null}. */
    String field() {
        return field;
    }
}
