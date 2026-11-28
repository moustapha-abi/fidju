package sn.fidju.driver;

/**
 * Schéma {@code DriverAvailability} du contrat : {@code OFF_DUTY} hors service ; {@code AVAILABLE} en service, sans
 * course ; {@code ON_RIDE} en service, course attribuée ou en cours. Nommé autrement que l'API publique
 * {@link DriverAvailability} du module, qui sert l'attribution.
 */
enum DriverAvailabilityStatus {
    OFF_DUTY,
    AVAILABLE,
    ON_RIDE
}
