package sn.fidju.fleet;

/**
 * État de l'échéance d'un plan d'entretien (schéma {@code MaintenanceDueStatus} du contrat), calculé à la lecture.
 *
 * <p>{@link #COMPLETED} (plan ponctuel réalisé) n'est pas encore produit : il viendra avec l'enregistrement des
 * entretiens réalisés (L1-FLT-02, partie suivante).
 */
public enum MaintenanceDueStatus {
    /** Échéance pas encore dans le préavis. */
    UPCOMING,
    /** Échéance dans le préavis, pas encore atteinte. */
    DUE_SOON,
    /** Échéance atteinte ou dépassée. */
    OVERDUE,
    /** Plan ponctuel réalisé. */
    COMPLETED,
    /** Plan désactivé. */
    INACTIVE
}
