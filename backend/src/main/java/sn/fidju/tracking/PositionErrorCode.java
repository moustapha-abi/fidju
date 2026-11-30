package sn.fidju.tracking;

/** Erreurs de {@code submitPositions}, chacune portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
enum PositionErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 400 : en-tête {@code Idempotency-Key} absent alors qu'il est obligatoire. */
    IDEMPOTENCY_KEY_MISSING(400, "Clé d'idempotence absente"),
    /** 404 : service inconnu, d'un autre chauffeur ou d'un autre véhicule que celui de la tablette appelante. */
    RESOURCE_NOT_FOUND(404, "Ressource introuvable"),
    /** 404 : paramètres de suivi jamais saisis ({@code getTrackingSettings}). */
    TRACKING_SETTINGS_NOT_SET(404, "Paramètres de suivi non saisis"),
    /** 409 : la tablette appelante n'est associée à aucun véhicule. */
    TABLET_NOT_ASSOCIATED(409, "Tablette non associée"),
    /** 409 : requête de même clé en cours de traitement. */
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
    /** 422 : même clé d'idempotence, requête différente. */
    IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée"),
    /** 422 : lot au-delà de la taille paramétrée. */
    POSITION_BATCH_TOO_LARGE(422, "Lot de positions trop grand");

    private final int httpStatus;
    private final String title;

    PositionErrorCode(int httpStatus, String title) {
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
