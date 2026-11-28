package sn.fidju.driver;

/** Statut d'une remise de caisse ({@code CashHandoverStatus} du contrat). */
enum CashHandoverStatus {
    /** Créée par le système à la fermeture du service, en attente de la validation du gestionnaire. */
    PENDING_VALIDATION,
    /** Validée par le gestionnaire (L1-DRV-02, partie 2). */
    VALIDATED
}
