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

    /**
     * Vrai pour une course ouverte au sens de la règle « une seule course ouverte par passager » (ADR 0069, contrat
     * 3.15.0, {@code createPassengerRide} ; index {@code rides_open_passenger_uk}, V45) : tout statut sauf {@code PAYEE}
     * et {@code ANNULEE}, {@code TERMINEE} comprise (course terminée pas encore payée). Sens propre à cette règle, distinct
     * de {@link #isActive()}.
     */
    public boolean isOpenForPassengerOrder() {
        return this != PAYEE && this != ANNULEE;
    }
}
