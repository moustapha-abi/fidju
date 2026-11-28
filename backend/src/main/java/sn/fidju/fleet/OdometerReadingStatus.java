package sn.fidju.fleet;

/** Statut d'un relevé de kilométrage (schéma {@code OdometerReadingStatus} du contrat). */
public enum OdometerReadingStatus {
    /** Relevé pris en compte : kilométrage du véhicule, contrôle des relevés suivants, échéances d'entretien. */
    VALID,
    /** Relevé erroné, invalidé par une correction, conservé dans l'historique mais ignoré par tous les contrôles. */
    INVALIDATED
}
