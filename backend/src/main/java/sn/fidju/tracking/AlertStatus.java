package sn.fidju.tracking;

/** Schéma {@code AlertStatus} du contrat. */
enum AlertStatus {
    /** À traiter. */
    OPEN,
    /** Prise en charge ({@code acknowledgeAlert}). */
    ACKNOWLEDGED,
    /**
     * Close automatiquement par le serveur (pour {@link AlertType#TABLET_SILENT} : retour des positions), ou, pour
     * {@link AlertType#HELD_DRIVER_ACTIONS} seulement, par l'accusé de réception.
     */
    RESOLVED
}
