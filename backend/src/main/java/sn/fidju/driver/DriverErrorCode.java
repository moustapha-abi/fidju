package sn.fidju.driver;

/** Erreurs du module, chacune portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
enum DriverErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 400 : en-tête {@code Idempotency-Key} absent alors qu'il est obligatoire. */
    IDEMPOTENCY_KEY_MISSING(400, "Clé d'idempotence absente"),
    /** 404 : ressource inconnue ou hors du périmètre de l'appelant. */
    RESOURCE_NOT_FOUND(404, "Ressource introuvable"),
    /** 404 : paramètres du module chauffeurs jamais saisis ({@code getDriverSettings}). */
    DRIVER_SETTINGS_NOT_SET(404, "Paramètres du module chauffeurs non saisis"),
    /** 409 : requête de même clé en cours de traitement. */
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
    /** 409 : véhicule déjà en service. */
    VEHICLE_IN_SHIFT(409, "Véhicule en service"),
    /** 409 : véhicule non {@code ACTIVE}. */
    VEHICLE_NOT_AVAILABLE(409, "Véhicule non disponible"),
    /** 409 : la tablette appelante n'est associée à aucun véhicule ({@code openShift}). */
    TABLET_NOT_ASSOCIATED(409, "Tablette non associée"),
    /** 409 : le chauffeur a déjà un service ouvert. */
    SHIFT_ALREADY_OPEN(409, "Service déjà ouvert"),
    /**
     * 409 : fermeture du service refusée, une course du service a un paiement Wave en attente ({@code closeShift},
     * ADR 0061, décision 6). La réponse porte {@code pendingWaveRides}.
     */
    WAVE_PAYMENT_PENDING(409, "Paiement Wave en attente"),
    /**
     * 409 : fermeture du service refusée, le chauffeur a une course {@code ACCEPTEE}, {@code SUR_PLACE} ou
     * {@code EN_COURSE} ({@code closeShift}).
     */
    RIDE_IN_PROGRESS(409, "Course en cours"),
    /** 409 : action qui exige un service ouvert. */
    NO_OPEN_SHIFT(409, "Aucun service ouvert"),
    /**
     * 409 : compte chauffeur désactivé, qui ne peut pas recevoir de créneau : chauffeur d'un créneau créé
     * ({@code createPlannedShift}) ou nouveau chauffeur d'un créneau modifié ({@code updatePlannedShift}).
     */
    DRIVER_NOT_AVAILABLE(409, "Chauffeur non disponible"),
    /** 409 : créneau qui chevauche un autre créneau du chauffeur ou du véhicule. */
    PLANNED_SHIFT_CONFLICT(409, "Créneau en conflit avec le planning"),
    /** 409 : créneau qui n'est plus à venir (début atteint), rattaché à un service ou annulé. */
    PLANNED_SHIFT_NOT_EDITABLE(409, "Créneau non modifiable"),
    /** 409 : remise de caisse déjà validée ({@code validateCashHandover}). */
    CASH_HANDOVER_ALREADY_VALIDATED(409, "Remise déjà validée"),
    /** 422 : écart de caisse non nul sans commentaire ({@code validateCashHandover}). */
    DISCREPANCY_COMMENT_REQUIRED(422, "Commentaire d'écart obligatoire"),
    /** 422 : même clé d'idempotence, requête différente. */
    IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée"),
    /** 422 : début de créneau, à la création ou à la modification, qui n'est pas postérieur à l'heure du cœur. */
    PLANNED_SHIFT_START_IN_PAST(422, "Début de créneau dans le passé"),
    /** 422 : kilométrage inférieur au dernier kilométrage connu. */
    ODOMETER_INVALID(422, "Kilométrage invalide"),
    /** 422 : fichier d'une pièce du dossier chauffeur vide, d'un format non accepté ou trop volumineux. */
    DOCUMENT_FILE_INVALID(422, "Fichier de pièce invalide"),
    /** 422 : permis de conduire sans date d'expiration. */
    DOCUMENT_EXPIRY_REQUIRED(422, "Date d'expiration obligatoire"),
    /**
     * 503 : image de pièce non traitée, une autre image étant en cours de traitement au-delà de l'attente maximale
     * ({@code uploadDriverDocument}). La réponse porte {@code Retry-After}.
     */
    DOCUMENT_PROCESSING_BUSY(503, "Traitement des pièces occupé");

    private final int httpStatus;
    private final String title;

    DriverErrorCode(int httpStatus, String title) {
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
