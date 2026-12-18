package sn.fidju.driver;

/**
 * Rôle de l'auteur de la fermeture d'un service ({@code Shift.closedByRole} du contrat, depuis 3.27.0) : le chauffeur
 * ({@code closeShift}) ou le gestionnaire de flotte ({@code closeShiftByManager}, ADR 0021). Un service fermé avant la
 * migration V56 l'a été par son chauffeur.
 */
enum ShiftClosedBy {
    DRIVER,
    FLEET_MANAGER
}
