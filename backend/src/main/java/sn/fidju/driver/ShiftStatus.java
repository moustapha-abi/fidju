package sn.fidju.driver;

/** Statut d'un service ({@code ShiftStatus} du contrat). */
enum ShiftStatus {
    /** Service en cours : le chauffeur est en service sur le véhicule. */
    OPEN,
    /** Service fermé : heure et kilométrage de fin enregistrés. */
    CLOSED
}
