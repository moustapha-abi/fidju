package sn.fidju.safety;

/** Erreurs du module, chacune portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
enum SafetyErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 400 : en-tête {@code Idempotency-Key} absent alors qu'il est obligatoire. */
    IDEMPOTENCY_KEY_MISSING(400, "Clé d'idempotence absente"),
    /** 404 : course inconnue, ou dont l'appelant n'est ni le passager ni le chauffeur attribué. */
    RESOURCE_NOT_FOUND(404, "Ressource introuvable"),
    /** 404 : paramètres d'escalade jamais saisis ({@code getSafetySettings}). */
    SAFETY_SETTINGS_NOT_SET(404, "Paramètres d'escalade non saisis"),
    /** 409 : course close ou pas encore attribuée ({@code triggerSafetyAlert}). */
    RIDE_NOT_ACTIVE(409, "Course non active"),
    /** 409 : course pas encore terminée ({@code rateRide}). */
    RIDE_NOT_FINISHED(409, "Course non terminée"),
    /** 409 : note déjà donnée par cet auteur pour cette course ({@code rateRide}). */
    RATING_ALREADY_SUBMITTED(409, "Note déjà donnée"),
    /** 409 : requête de même clé en cours de traitement. */
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
    /** 422 : même clé d'idempotence, requête différente. */
    IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée");

    private final int httpStatus;
    private final String title;

    SafetyErrorCode(int httpStatus, String title) {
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
