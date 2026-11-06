package sn.fidju.payment;

/** Erreurs du module, chacune portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
enum PaymentErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 400 : en-tête {@code Idempotency-Key} absent alors qu'il est obligatoire. */
    IDEMPOTENCY_KEY_MISSING(400, "Clé d'idempotence absente"),
    /** 404 : ressource inconnue ou hors du périmètre de l'appelant. */
    RESOURCE_NOT_FOUND(404, "Ressource introuvable"),
    /** 409 : requête de même clé en cours de traitement. */
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
    /** 409 : course déjà payée. */
    PAYMENT_ALREADY_COMPLETED(409, "Course déjà payée"),
    /** 409 : statut de course qui n'autorise pas ce paiement. */
    PAYMENT_NOT_ALLOWED_IN_STATUS(409, "Paiement non autorisé dans ce statut"),
    /** 422 : même clé d'idempotence, requête différente. */
    IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée"),
    /** 422 : montant encaissé différent du montant dû, sans motif. */
    CASH_DISCREPANCY_REASON_REQUIRED(422, "Motif d'écart obligatoire");

    private final int httpStatus;
    private final String title;

    PaymentErrorCode(int httpStatus, String title) {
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
