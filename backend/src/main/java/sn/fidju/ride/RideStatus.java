package sn.fidju.ride;

/** Statut d'une course ({@code RideStatus} du contrat ; cycle de la section 6 du dossier de conception). */
public enum RideStatus {
    DEMANDEE,
    RECHERCHE,
    DISPATCH_OPERATEUR,
    ACCEPTEE,
    SUR_PLACE,
    EN_COURSE,
    TERMINEE,
    PAYEE,
    ANNULEE;

    /**
     * Vrai pour une course active du chauffeur : {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} (refus
     * {@code 409 RIDE_IN_PROGRESS} du contrat).
     */
    public boolean isActive() {
        return this == ACCEPTEE || this == SUR_PLACE || this == EN_COURSE;
    }
}
