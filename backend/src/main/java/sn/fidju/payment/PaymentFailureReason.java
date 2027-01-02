package sn.fidju.payment;

/**
 * Schéma {@code PaymentFailureReason} du contrat : cause normalisée d'un paiement {@code FAILED}. Aucune valeur ne dit
 * pourquoi le compte du payeur a refusé ; le code brut du fournisseur n'est gardé nulle part.
 */
enum PaymentFailureReason {
    /** Refus dont le fournisseur nomme la cause. */
    PROVIDER_DECLINED,
    /** Repli : code absent, inconnu ou générique. */
    PROVIDER_ERROR
}
