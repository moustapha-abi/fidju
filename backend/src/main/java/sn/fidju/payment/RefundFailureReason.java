package sn.fidju.payment;

/** Schéma {@code RefundFailureReason} du contrat : cause normalisée d'un remboursement {@code FAILED}. */
enum RefundFailureReason {
    /** Refus explicite du fournisseur, quelle qu'en soit la cause. */
    PROVIDER_DECLINED,
    /** Il est certain que la demande n'est pas partie chez le fournisseur. */
    NOT_SENT,
    /** Échec constaté par le support auprès du fournisseur. */
    SUPPORT_REPORTED
}
