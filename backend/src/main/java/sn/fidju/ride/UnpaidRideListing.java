package sn.fidju.ride;

/**
 * Interface fournisseur (SPI) : durée de séjour d'une course impayée dans « Courses non payées »
 * ({@code unpaidRideListingDays}), implémentée par le module {@code payment}, qui tient ce paramètre et que le module
 * Courses ne peut pas appeler sans cycle. Sert au refus de la suppression d'un compte (L1-ACC-03).
 */
public interface UnpaidRideListing {

    /** Durée de séjour en vigueur, en jours de 24 heures. */
    int unpaidRideListingDays();
}
