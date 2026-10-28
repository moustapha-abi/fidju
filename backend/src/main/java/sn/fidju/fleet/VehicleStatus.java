package sn.fidju.fleet;

/** Statut d'un véhicule ({@code VehicleStatus} du contrat). */
public enum VehicleStatus {
    /** Utilisable en service et proposé au dispatch. */
    ACTIVE,
    /** En entretien : aucun service ne s'ouvre dessus, il n'est plus proposé au dispatch. */
    MAINTENANCE,
    /** Sorti de la flotte. */
    RETIRED
}
