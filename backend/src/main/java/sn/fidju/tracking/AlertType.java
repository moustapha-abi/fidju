package sn.fidju.tracking;

/**
 * Schéma {@code AlertType} du contrat. Seuls {@link #TABLET_SILENT} (L1-TRK-02), {@link #MAINTENANCE_DUE} (L1-FLT-02,
 * {@link MaintenanceDueAlerts}) et {@link #SAFETY} (L1-SAF-01, partie 1 : {@link SafetyAlerts}, appelée par le module
 * {@code safety} par {@link AlertRegistry}), {@link #OUT_OF_ZONE}, {@link #HELD_DRIVER_ACTIONS}
 * ({@link HeldDriverActionsService}) et {@link #HELD_SAFETY_ALERT} ({@link HeldSafetyAlerts}) sont produits pour l'instant ; les autres types viendront avec leurs
 * stories, mais le registre, ses contrôles en base et le filtrage par rôle ({@link AlertVisibility}) les connaissent
 * déjà.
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
    OFF_SCHEDULE_SHIFT,
    /** Actions gardées sur un téléphone pour un chauffeur déconnecté ; {@code FLEET_MANAGER} seulement. */
    HELD_DRIVER_ACTIONS,
    /** Alerte de sécurité gardée sur un téléphone (ADR 0093) ; visibilité de {@link #SAFETY}. */
    HELD_SAFETY_ALERT
}
