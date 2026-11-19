package sn.fidju.dispatch;

/** Erreurs des routes des paramètres d'attribution, chacune portant le nom d'un code {@code ErrorCode} du contrat. */
enum DispatchErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 404 : aucun {@code updateDispatchSettings} n'a jamais réussi. */
    DISPATCH_SETTINGS_NOT_SET(404, "Paramètres d'attribution non saisis"),
    /** 409 : requête de même clé d'idempotence en cours de traitement. */
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
    /** 422 : même clé d'idempotence, requête différente. */
    IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée");

    private final int httpStatus;
    private final String title;

    DispatchErrorCode(int httpStatus, String title) {
        this.httpStatus = httpStatus;
        this.title = title;
    }

    int httpStatus() {
        return httpStatus;
    }

    /** Titre du Problem Details, stable pour un même code. */
    String title() {
        return title;
    }
}
