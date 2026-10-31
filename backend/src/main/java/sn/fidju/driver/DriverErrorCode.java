package sn.fidju.driver;

/** Erreurs du module, chacune portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
enum DriverErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 400 : en-tête {@code Idempotency-Key} absent alors qu'il est obligatoire. */
    IDEMPOTENCY_KEY_MISSING(400, "Clé d'idempotence absente"),
    /** 404 : ressource inconnue ou hors du périmètre de l'appelant. */
    RESOURCE_NOT_FOUND(404, "Ressource introuvable"),
    /** 409 : requête de même clé en cours de traitement. */
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
    /** 409 : véhicule déjà en service. */
    VEHICLE_IN_SHIFT(409, "Véhicule en service"),
    /** 409 : véhicule non {@code ACTIVE}. */
    VEHICLE_NOT_AVAILABLE(409, "Véhicule non disponible"),
    /** 409 : le chauffeur a déjà un service ouvert. */
    SHIFT_ALREADY_OPEN(409, "Service déjà ouvert"),
    /** 409 : action qui exige un service ouvert. */
    NO_OPEN_SHIFT(409, "Aucun service ouvert"),
    /** 409 : créneau qui chevauche un autre créneau du chauffeur ou du véhicule. */
    PLANNED_SHIFT_CONFLICT(409, "Créneau en conflit avec le planning"),
    /** 409 : créneau annulé ou déjà rattaché à un service. */
    PLANNED_SHIFT_NOT_EDITABLE(409, "Créneau non modifiable"),
    /** 422 : même clé d'idempotence, requête différente. */
    IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée"),
    /** 422 : kilométrage inférieur au dernier kilométrage connu. */
    ODOMETER_INVALID(422, "Kilométrage invalide");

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
