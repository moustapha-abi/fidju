package sn.fidju.payment;

/** Erreurs du module, chacune portant le nom d'un code {@code ErrorCode} du contrat et son statut HTTP. */
enum PaymentErrorCode {
    /** 400 : champ absent ou invalide. */
    VALIDATION_ERROR(400, "Requête invalide"),
    /** 400 : en-tête {@code Idempotency-Key} absent alors qu'il est obligatoire. */
    IDEMPOTENCY_KEY_MISSING(400, "Clé d'idempotence absente"),
    WEBHOOK_PAYLOAD_INVALID(400, "Notification illisible"),
    WEBHOOK_SIGNATURE_INVALID(401, "Signature de notification invalide"),
    /** 404 : ressource inconnue ou hors du périmètre de l'appelant. */
    RESOURCE_NOT_FOUND(404, "Ressource introuvable"),
    /** 409 : requête de même clé en cours de traitement. */
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
    /** 409 : course déjà payée. */
    PAYMENT_ALREADY_COMPLETED(409, "Course déjà payée"),
    /** 409 : paiement mobile déjà en attente pour la course. */
    PAYMENT_IN_PROGRESS(409, "Paiement en attente"),
    /** 409 : statut de course qui n'autorise pas ce paiement. */
    PAYMENT_NOT_ALLOWED_IN_STATUS(409, "Paiement non autorisé dans ce statut"),
    /** 409 : course pas encore payée, reçu indisponible ({@code getRideReceipt}, L1-PAY-04). */
    RIDE_NOT_PAID(409, "Course non payée"),
    /** 409 : remise de caisse du service déjà validée (ADR 0012) : encaissement refusé, course laissée non payée. */
    CASH_HANDOVER_ALREADY_VALIDATED(409, "Remise déjà validée"),
    /**
     * 422 : moyen de paiement non ouvert : Orange Money (lot 2) ou Wave en ligne non configuré
     * ({@code initiateMobileMoneyPayment}), ou déclaration par le QR fixe du marchand quand le réglage « paiement Wave par QR
     * fixe actif » est inactif ({@code declareWaveQrPayment}, ADR 0089).
     */
    PAYMENT_PROVIDER_NOT_AVAILABLE(422, "Moyen de paiement non disponible"),
    /** 422 : montant déclaré différent du montant dû de la course ({@code declareWaveQrPayment}, ADR 0082, décision 3). */
    PAYMENT_AMOUNT_MISMATCH(422, "Montant différent du montant dû"),
    /** 422 : même clé d'idempotence, requête différente. */
    IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée"),
    /** 422 : montant encaissé différent du montant dû, sans motif. */
    CASH_DISCREPANCY_REASON_REQUIRED(422, "Motif d'écart obligatoire"),
    /** 409 : paiement non réussi, rien à rembourser. */
    REFUND_NOT_ALLOWED(409, "Remboursement impossible"),
    /** 409 : paiement déjà remboursé. */
    REFUND_ALREADY_REFUNDED(409, "Paiement déjà remboursé"),
    /** 409 : remboursement en attente ou à vérifier. */
    REFUND_PENDING(409, "Remboursement en attente"),
    /** 422 : montant différent du montant payé. */
    REFUND_PARTIAL_NOT_ALLOWED(422, "Remboursement total seulement"),
    /** 422 : remboursement par le fournisseur indisponible pour ce paiement. */
    REFUND_PROVIDER_NOT_SUPPORTED(422, "Remboursement par le fournisseur indisponible"),
    /** 422 : remboursement manuel sans description. */
    REFUND_DETAILS_REQUIRED(422, "Description obligatoire"),
    /** 409 : remboursement qui n'attend pas que le support note son issue. */
    REFUND_OUTCOME_NOT_ALLOWED(409, "Issue non saisissable"),
    /** 422 : issue « remboursé » notée sans la référence du remboursement chez Wave. */
    REFUND_PROVIDER_REFERENCE_REQUIRED(422, "Référence Wave obligatoire"),
    /** 422 : course sans numéro de téléphone pour l'envoi du reçu ({@code sendRideReceiptSms}). */
    RECEIPT_RECIPIENT_UNKNOWN(422, "Destinataire du reçu inconnu"),
    /** 429 : envoi du reçu non ouvert ou limite atteinte ; jamais mémorisé avec une clé d'idempotence. */
    RATE_LIMITED(429, "Trop de requêtes"),
    /** 502 : le fournisseur de paiement a refusé ou n'a pas répondu. */
    PAYMENT_PROVIDER_ERROR(502, "Erreur du fournisseur de paiement");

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
