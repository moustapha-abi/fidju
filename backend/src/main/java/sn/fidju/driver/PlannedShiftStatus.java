package sn.fidju.driver;

/**
 * Statut d'un créneau planifié ({@code PlannedShiftStatus} du contrat).
 *
 * <p>Seuls {@link #PLANNED}, {@link #STARTED} et {@link #CANCELLED} sont enregistrés (contrainte
 * {@code planned_shifts_status_ck}). {@link #MISSED} est calculé à la lecture : créneau {@code PLANNED} dont la fin est
 * passée ({@link PlannedShiftRules#status}).
 */
enum PlannedShiftStatus {
    /** À venir, ou en cours sans service ouvert. */
    PLANNED,
    /** Un service y est rattaché (partie 2 de L1-DRV-04). */
    STARTED,
    /** Annulé par le gestionnaire. */
    CANCELLED,
    /** Créneau passé sans service rattaché ; jamais enregistré. */
    MISSED
}
