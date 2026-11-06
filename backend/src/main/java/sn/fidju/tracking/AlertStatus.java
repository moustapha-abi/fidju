package sn.fidju.tracking;

/** Schéma {@code AlertStatus} du contrat. */
enum AlertStatus {
    /** À traiter. */
    OPEN,
    /** Prise en charge ({@code acknowledgeAlert}). */
    ACKNOWLEDGED,
    /** Close automatiquement par le serveur (pour {@link AlertType#TABLET_SILENT} : retour des positions). */
    RESOLVED
}
