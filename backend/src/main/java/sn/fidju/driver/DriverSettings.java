package sn.fidju.driver;

/**
 * Paramètres du module chauffeurs en vigueur (schéma {@code DriverSettings} du contrat) : préavis d'expiration du permis
 * et tolérance de prise de service par rapport au planning. Aucune valeur par défaut et aucune borne haute (question
 * ouverte 122 du README du contrat) : ce sont les valeurs que l'administrateur a saisies.
 *
 * @param licenseExpiryNoticeDays préavis d'expiration du permis, en jours, au moins 1
 * @param plannedShiftToleranceMinutes écart admis entre l'ouverture du service et le créneau, en minutes, au moins 0
 */
record DriverSettings(int licenseExpiryNoticeDays, int plannedShiftToleranceMinutes) {

    DriverSettings {
        if (licenseExpiryNoticeDays < DriverSettingsRules.MIN_NOTICE_DAYS
                || plannedShiftToleranceMinutes < DriverSettingsRules.MIN_TOLERANCE_MINUTES) {
            throw new IllegalArgumentException("Paramètres du module chauffeurs hors bornes.");
        }
    }
}
