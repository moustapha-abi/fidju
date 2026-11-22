package sn.fidju.notification;

/** Erreurs de la gestion des jetons push, chacune portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
enum PushDeviceErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 400 : en-tête {@code Idempotency-Key} absent alors qu'il est obligatoire. */
    IDEMPOTENCY_KEY_MISSING(400, "Clé d'idempotence absente"),
    /** 409 : installation rattachée à un autre compte, avec un autre jeton que celui reçu (L1-NOT-01, constat C1). */
    PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT(409, "Installation rattachée à un autre compte"),
    /** 409 : requête de même clé en cours de traitement. */
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
    /** 422 : même clé d'idempotence, requête différente. */
    IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée");

    private final int httpStatus;
    private final String title;

    PushDeviceErrorCode(int httpStatus, String title) {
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
