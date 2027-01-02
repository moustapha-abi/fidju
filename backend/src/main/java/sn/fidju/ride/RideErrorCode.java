package sn.fidju.ride;

/** Erreurs du module, chacune portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
enum RideErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 400 : en-tête {@code Idempotency-Key} absent alors qu'il est obligatoire. */
    IDEMPOTENCY_KEY_MISSING(400, "Clé d'idempotence absente"),
    /** 404 : ressource inconnue ou hors du périmètre de l'appelant. */
    RESOURCE_NOT_FOUND(404, "Ressource introuvable"),
    /**
     * 404 : lien de partage inconnu, expiré, arrêté après la course ou d'un compte en suppression
     * ({@code getSharedRide}).
     */
    SHARE_LINK_NOT_FOUND(404, "Lien de partage introuvable"),
    /** 409 : requête de même clé en cours de traitement. */
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
    /**
     * 409 : le passager a déjà une course ouverte ({@code createPassengerRide}, ADR 0069). Distinct de
     * {@code IDEMPOTENCY_REQUEST_IN_PROGRESS}.
     */
    PASSENGER_RIDE_ALREADY_OPEN(409, "Course déjà ouverte"),
    /** 409 : action qui exige un service ouvert. */
    NO_OPEN_SHIFT(409, "Aucun service ouvert"),
    /** 409 : une course est en cours. */
    RIDE_IN_PROGRESS(409, "Course en cours"),
    /** 409 : course déjà prise en charge ou close, qui ne peut plus être annulée. */
    RIDE_NOT_CANCELLABLE(409, "Course non annulable"),
    /** 409 : course qui n'est pas au statut {@code DISPATCH_OPERATEUR} ({@code assignRideManually}). */
    RIDE_NOT_AWAITING_OPERATOR(409, "Course hors attente d'attribution"),
    /**
     * 409 : transition interdite depuis le statut courant ({@code markRideArrived}, {@code startRide},
     * {@code completeRide}).
     */
    INVALID_RIDE_TRANSITION(409, "Transition de course interdite"),
    /**
     * 409 : destination non modifiable ({@code setRideDropoff}) : course d'une autre origine que {@code HELEE}, ou
     * hélée hors du statut {@code EN_COURSE}.
     */
    DROPOFF_NOT_EDITABLE(409, "Destination non modifiable"),
    /** 409 : course finie, dont le trajet ne se partage plus ({@code createRideShareLink}). */
    RIDE_NOT_ACTIVE(409, "Course non active"),
    /** 429 : plafond atteint ou partage fermé ({@code createRideShareLink}), jamais mémorisé. */
    RATE_LIMITED(429, "Trop de requêtes"),
    /** 409 : chauffeur hors service, occupé, ou dont le véhicule n'est pas {@code ACTIVE}. */
    DRIVER_NOT_AVAILABLE(409, "Chauffeur non disponible"),
    /** 422 : même clé d'idempotence, requête différente. */
    IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée"),
    /** 422 : course hélée terminée sans destination ({@code completeRide}). */
    DROPOFF_REQUIRED(422, "Destination obligatoire"),
    /** 422 : départ ou arrivée hors zone de service. */
    OUTSIDE_SERVICE_AREA(422, "Hors zone de service"),
    /** 422 : estimation de prix expirée ou antérieure à une modification du tarif. */
    ESTIMATE_EXPIRED(422, "Estimation expirée"),
    /** 422 : nombre total d'usages du code promotionnel atteint à la création de la course. */
    PROMO_CODE_EXHAUSTED(422, "Code promotionnel épuisé"),
    /** 422 : limite d'usages du code atteinte pour ce passager à la création de la course. */
    PROMO_CODE_PASSENGER_LIMIT_REACHED(422, "Limite du code promotionnel atteinte"),
    /** 422 : moyen de paiement non ouvert (Orange Money au lot 1). */
    PAYMENT_PROVIDER_NOT_AVAILABLE(422, "Moyen de paiement non disponible");

    private final int httpStatus;
    private final String title;

    RideErrorCode(int httpStatus, String title) {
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
