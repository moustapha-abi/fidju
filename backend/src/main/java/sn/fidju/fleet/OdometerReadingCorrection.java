package sn.fidju.fleet;

/**
 * Résultat d'une correction de relevé (schéma {@code OdometerReadingCorrection} du contrat,
 * {@code correctOdometerReading}).
 *
 * @param invalidatedReading relevé visé, désormais {@code INVALIDATED}
 * @param replacementReading relevé de remplacement, d'origine {@code CORRECTION}
 * @param vehicleOdometerKm kilométrage du véhicule après la correction (dernier relevé valide)
 */
public record OdometerReadingCorrection(
        OdometerReading invalidatedReading, OdometerReading replacementReading, long vehicleOdometerKm) {}
