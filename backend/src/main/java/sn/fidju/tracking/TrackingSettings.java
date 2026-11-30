package sn.fidju.tracking;

import java.time.DayOfWeek;
import java.util.List;

/**
 * Paramètres de suivi en vigueur (schéma {@code TrackingSettings} du contrat 3.18.0), réponse de
 * {@code getTrackingSettings} et de {@code updateTrackingSettings}. Aucune valeur par défaut : une instance n'existe
 * que si un administrateur a saisi les cinq valeurs. Aucune donnée personnelle.
 *
 * @param reportingIntervals cadences d'envoi (secondes)
 * @param operatingHours heures d'ouverture, fuseau {@code Africa/Dakar}
 * @param offDutyMovementThresholdMeters seuil de déplacement hors service, au moins 1
 * @param silentTabletThresholdSeconds délai de la tablette silencieuse, au moins 1
 * @param maxBatchSize nombre maximal de points par lot, au moins 1
 */
record TrackingSettings(
        ReportingIntervals reportingIntervals,
        OperatingHours operatingHours,
        int offDutyMovementThresholdMeters,
        int silentTabletThresholdSeconds,
        int maxBatchSize) {

    /** Schéma {@code ReportingIntervals} : chaque cadence est un entier d'au moins 1. */
    record ReportingIntervals(int idleSeconds, int onRideSeconds, int offDutySeconds) {}

    /** Schéma {@code OperatingHours} : le fuseau est toujours {@link TrackingSettingsRules#TIME_ZONE}. */
    record OperatingHours(String timeZone, List<Slot> slots) {}

    /**
     * Schéma {@code OperatingHoursSlot}. Les jours sont rendus par leur nom anglais en majuscules ({@code MONDAY}...),
     * dans l'ordre saisi, sans doublon ; les heures au format {@code HH:MM}. {@code closesAt} antérieure à
     * {@code opensAt} désigne une plage qui passe minuit (rattachée au jour d'ouverture).
     */
    record Slot(List<DayOfWeek> daysOfWeek, String opensAt, String closesAt) {}
}
