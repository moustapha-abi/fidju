package sn.fidju.fleet;

/**
 * État de l'échéance d'un plan d'entretien (schéma {@code MaintenanceDueStatus} du contrat), calculé à la lecture.
 *
 * <p>L'alerte {@code MAINTENANCE_DUE} du plan est ouverte tant que l'état est {@link #DUE_SOON} ou {@link #OVERDUE}
 * (contrat, {@code AlertType} : « échéance atteinte ou dans son préavis » ; sans préavis, ouverte à l'échéance), et
 * fermée dans les autres états ({@link #isDue}).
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
    INACTIVE;

    /** Vrai si l'échéance est dans son préavis ou atteinte : l'alerte {@code MAINTENANCE_DUE} doit être ouverte. */
    public boolean isDue() {
        return this == DUE_SOON || this == OVERDUE;
    }
}
