package sn.fidju.payment;

/** {@code RefundMode} du contrat. */
enum RefundMode {
    /** Par l'API marchande du fournisseur (Wave en ligne). */
    PROVIDER,
    /** Opération faite hors de la plateforme et tracée. */
    MANUAL
}
