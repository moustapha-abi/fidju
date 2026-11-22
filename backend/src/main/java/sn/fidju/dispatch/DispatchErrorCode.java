package sn.fidju.dispatch;

/**
 * Erreurs des routes du module (paramètres d'attribution, réponses du chauffeur à une proposition), chacune portant le
 * nom d'un code {@code ErrorCode} du contrat.
 */
enum DispatchErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 400 : {@code Idempotency-Key} absent sur une opération où il est obligatoire. */
    IDEMPOTENCY_KEY_MISSING(400, "Clé d'idempotence absente"),
    /** 404 : proposition inconnue, d'un autre chauffeur, ou d'un autre véhicule que celui de la tablette appelante. */
    RESOURCE_NOT_FOUND(404, "Ressource introuvable"),
    /** 409 : délai de réponse à la proposition dépassé. */
    OFFER_EXPIRED(409, "Délai de réponse dépassé"),
    /** 409 : proposition déjà traitée (acceptée, refusée ou retirée). */
    OFFER_ALREADY_ANSWERED(409, "Proposition déjà traitée"),
    /** 409 : chauffeur hors service, sur un autre service, ou déjà en course au moment d'accepter. */
    DRIVER_NOT_AVAILABLE(409, "Chauffeur non disponible"),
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
