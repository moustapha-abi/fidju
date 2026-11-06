package sn.fidju.tracking;

/**
 * Schéma {@code AlertType} du contrat. Seul {@link #TABLET_SILENT} est produit pour l'instant (L1-TRK-02) ; les autres
 * types viendront avec leurs stories, mais le registre, ses contrôles en base et le filtrage par rôle
 * ({@link AlertVisibility}) les connaissent déjà.
 */
enum AlertType {
    /** Tablette sans position reçue pendant un service. */
    TABLET_SILENT,
    /** Sortie de la zone de service pendant un service. */
    OUT_OF_ZONE,
    /** Circulation hors service pendant les heures d'ouverture (ADR 0011) ; {@code FLEET_MANAGER} seulement. */
    OFF_DUTY_MOVEMENT,
    /** Alerte de sécurité d'un passager ou d'un chauffeur. */
    SAFETY,
    /** Entretien dû. */
    MAINTENANCE_DUE,
    /** Permis du chauffeur expiré ou dans le préavis ; {@code FLEET_MANAGER} et {@code ADMIN} seulement. */
    DRIVER_LICENSE_EXPIRING,
    /** Prise de service hors planning ; {@code FLEET_MANAGER} seulement. */
    OFF_SCHEDULE_SHIFT
}
