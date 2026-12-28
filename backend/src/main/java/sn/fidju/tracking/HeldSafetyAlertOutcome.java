package sn.fidju.tracking;

/** Schéma {@code HeldSafetyAlertOutcome} du contrat : issue d'une alerte {@code HELD_SAFETY_ALERT} (ADR 0093). */
enum HeldSafetyAlertOutcome {
    /** L'alerte {@code SAFETY} réelle est arrivée : fermeture automatique. */
    SAFETY_ALERT_RECEIVED,
    /** Supprimée par le téléphone à 72 heures ; accusé exigé. */
    EXPIRED_ON_PHONE,
    /** Plus gardée sans alerte réelle connue ; accusé exigé. */
    NO_LONGER_HELD
}
