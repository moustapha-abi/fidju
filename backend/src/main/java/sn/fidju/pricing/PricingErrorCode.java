package sn.fidju.pricing;

/** Erreurs du module, chacune portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
enum PricingErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 400 : en-tête {@code Idempotency-Key} absent alors qu'il est obligatoire. */
    IDEMPOTENCY_KEY_MISSING(400, "Clé d'idempotence absente"),
    /** 409 : requête de même clé en cours de traitement. */
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
    /** 422 : même clé d'idempotence, requête différente. */
    IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée"),
    /** 422 : départ ou arrivée hors de la zone de service. */
    OUTSIDE_SERVICE_AREA(422, "Hors de la zone de service"),
    /** 422 : code promotionnel inconnu, inactif ou hors de sa période de validité. */
    PROMO_CODE_INVALID(422, "Code promotionnel invalide");

    private final int httpStatus;
    private final String title;

    PricingErrorCode(int httpStatus, String title) {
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
