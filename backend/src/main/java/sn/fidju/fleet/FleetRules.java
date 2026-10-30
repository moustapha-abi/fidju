package sn.fidju.fleet;

import java.time.LocalDate;
import java.util.regex.Pattern;

/**
 * Règles de saisie des véhicules, des tablettes et des plans d'entretien, reprises des schémas {@code VehicleCreate},
 * {@code VehicleUpdate}, {@code TabletCreate}, {@code TabletUpdate}, {@code MaintenancePlanCreate} et
 * {@code MaintenancePlanUpdate} du contrat. Les mêmes bornes sont tenues en base (migrations V1 et V7).
 *
 * <p>Les textes sont débarrassés de leurs espaces de début et de fin ; un texte facultatif vide devient absent.
 */
final class FleetRules {

    static final int PLATE_NUMBER_MAX = 20;
    static final int FLEET_NUMBER_MAX = 10;
    static final int MODEL_MAX = 100;
    static final int SIM_NUMBER_MAX = 20;
    static final int APP_VERSION_MAX = 30;
    static final int MAINTENANCE_LABEL_MAX = 100;
    static final LocalDate MIN_DUE_DATE = LocalDate.of(1, 1, 1);
    static final LocalDate MAX_DUE_DATE = LocalDate.of(9999, 12, 31);
    static final int PAGE_LIMIT_DEFAULT = 20;
    static final int PAGE_LIMIT_MAX = 100;

    private static final Pattern IMEI = Pattern.compile("[0-9]{15}");

    private FleetRules() {}

    static String plateNumber(String value) {
        return requiredText("plateNumber", value, PLATE_NUMBER_MAX);
    }

    static String fleetNumber(String value) {
        return optionalText("fleetNumber", value, FLEET_NUMBER_MAX);
    }

    static String model(String value) {
        return requiredText("model", value, MODEL_MAX);
    }

    static int seatCapacity(int value) {
        if (value < 1) {
            throw FleetException.invalid("seatCapacity", "La capacité doit être d'au moins une place.");
        }
        return value;
    }

    static long odometerKm(long value) {
        if (value < 0) {
            throw FleetException.invalid("odometerKm", "Le kilométrage ne peut pas être négatif.");
        }
        return value;
    }

    static String imei(String value) {
        rejectControlCharacters("imei", value);
        String imei = value == null ? null : value.strip();
        if (imei == null || !IMEI.matcher(imei).matches()) {
            throw FleetException.invalid("imei", "L'IMEI doit compter exactement 15 chiffres.");
        }
        return imei;
    }

    static String simNumber(String value) {
        return requiredText("simNumber", value, SIM_NUMBER_MAX);
    }

    static String appVersion(String value) {
        return optionalText("appVersion", value, APP_VERSION_MAX);
    }

    // ---------------------------------------------------------------- plans d'entretien (MaintenancePlanCreate)

    /** Nature de l'entretien : texte libre du gestionnaire, de 1 à 100 caractères ; aucune liste imposée. */
    static String maintenanceLabel(String value) {
        return requiredText("label", value, MAINTENANCE_LABEL_MAX);
    }

    /** Kilométrage d'échéance ou préavis en kilomètres : positif ou nul ({@code minimum: 0}). */
    static Long zeroOrMoreKm(String field, Long value) {
        if (value != null && value < 0) {
            throw FleetException.invalid(field, "Le champ " + field + " ne peut pas être négatif.");
        }
        return value;
    }

    /** Préavis en jours : positif ou nul ({@code minimum: 0}). */
    static Integer zeroOrMoreDays(String field, Integer value) {
        if (value != null && value < 0) {
            throw FleetException.invalid(field, "Le champ " + field + " ne peut pas être négatif.");
        }
        return value;
    }

    /** Périodicité en kilomètres : au moins 1 ({@code minimum: 1}). */
    static Long intervalKm(Long value) {
        if (value != null && value < 1) {
            throw FleetException.invalid("intervalKm", "La périodicité en kilomètres doit être d'au moins 1.");
        }
        return value;
    }

    /** Périodicité en jours : au moins 1 ({@code minimum: 1}). */
    static Integer intervalDays(Integer value) {
        if (value != null && value < 1) {
            throw FleetException.invalid("intervalDays", "La périodicité en jours doit être d'au moins 1.");
        }
        return value;
    }

    /**
     * Échéance par date : année de 1 à 9999 (forme {@code YYYY-MM-DD} du contrat), pour rester dans ce que la base et les
     * clients savent représenter.
     */
    static LocalDate dueDate(LocalDate value) {
        if (value != null && (value.isBefore(MIN_DUE_DATE) || value.isAfter(MAX_DUE_DATE))) {
            throw FleetException.invalid("dueDate", "La date d'échéance est hors de la plage acceptée.");
        }
        return value;
    }

    /** Au moins une échéance, par kilométrage ou par date ({@code anyOf} de {@code MaintenancePlanCreate}). */
    static void atLeastOneDue(Long dueOdometerKm, LocalDate dueDate) {
        if (dueOdometerKm == null && dueDate == null) {
            throw new FleetException(
                    FleetErrorCode.VALIDATION_ERROR,
                    "Au moins une échéance est obligatoire : dueOdometerKm ou dueDate.");
        }
    }

    /** Taille d'une page de liste (paramètre {@code Limit} du contrat) : de 1 à 100, 20 si elle est absente. */
    static int pageLimit(Integer value) {
        if (value == null) {
            return PAGE_LIMIT_DEFAULT;
        }
        if (value < 1 || value > PAGE_LIMIT_MAX) {
            throw FleetException.invalid(
                    "limit", "La taille de page doit être comprise entre 1 et " + PAGE_LIMIT_MAX + ".");
        }
        return value;
    }

    private static String requiredText(String field, String value, int max) {
        rejectControlCharacters(field, value);
        String text = value == null ? "" : value.strip();
        if (text.isEmpty()) {
            throw FleetException.invalid(field, "Le champ " + field + " est obligatoire.");
        }
        return checkLength(field, text, max);
    }

    private static String optionalText(String field, String value, int max) {
        rejectControlCharacters(field, value);
        String text = value == null ? "" : value.strip();
        return text.isEmpty() ? null : checkLength(field, text, max);
    }

    /**
     * Refuse tout caractère de contrôle Unicode (catégorie Cc : NUL, tabulation, retour à la ligne…), même en début ou
     * en fin de texte, avant le retrait des espaces (C58). Le message ne recopie pas la valeur.
     */
    private static void rejectControlCharacters(String field, String value) {
        if (value != null && value.codePoints().anyMatch(c -> Character.getType(c) == Character.CONTROL)) {
            throw FleetException.invalid(field, "Le champ " + field + " contient un caractère de contrôle.");
        }
    }

    private static String checkLength(String field, String text, int max) {
        if (text.length() > max) {
            throw FleetException.invalid(field, "Le champ " + field + " dépasse " + max + " caractères.");
        }
        return text;
    }
}
