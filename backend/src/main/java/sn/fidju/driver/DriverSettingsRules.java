package sn.fidju.driver;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Règles de saisie des paramètres du module chauffeurs, reprises du schéma {@code DriverSettings} du contrat : les deux
 * champs sont obligatoires, entiers JSON sur 32 bits ; préavis d'au moins 1 jour, tolérance d'au moins 0 minute.
 */
final class DriverSettingsRules {

    static final String NOTICE_FIELD = "licenseExpiryNoticeDays";
    static final String TOLERANCE_FIELD = "plannedShiftToleranceMinutes";
    static final int MIN_NOTICE_DAYS = 1;
    static final int MIN_TOLERANCE_MINUTES = 0;

    private DriverSettingsRules() {}

    /**
     * Les deux champs ensemble : le premier invalide, dans l'ordre du schéma, est celui qui est signalé.
     *
     * @throws DriverException {@code VALIDATION_ERROR} avec le nom du champ
     */
    static DriverSettings settings(JsonNode noticeDays, JsonNode toleranceMinutes) {
        return new DriverSettings(
                integer(NOTICE_FIELD, noticeDays, MIN_NOTICE_DAYS),
                integer(TOLERANCE_FIELD, toleranceMinutes, MIN_TOLERANCE_MINUTES));
    }

    /** Absent, {@code null}, décimal, texte, booléen, sous le minimum ou hors int32 : refusé sans conversion. */
    private static int integer(String field, JsonNode value, int minimum) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            throw DriverException.invalid(field, "Le champ " + field + " est obligatoire.");
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < minimum) {
            throw DriverException.invalid(
                    field, "Le champ " + field + " doit être un nombre entier, au moins " + minimum + ".");
        }
        return value.intValue();
    }
}
