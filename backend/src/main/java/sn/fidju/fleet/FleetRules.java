package sn.fidju.fleet;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;

/**
 * Règles de saisie des véhicules, des tablettes, des plans d'entretien et des entretiens réalisés, reprises des schémas
 * {@code VehicleCreate}, {@code VehicleUpdate}, {@code TabletCreate}, {@code TabletUpdate}, {@code MaintenancePlanCreate},
 * {@code MaintenancePlanUpdate}, {@code MaintenanceRecordCreate}, {@code OdometerReadingCreate} et
 * {@code OdometerReadingCorrectionCreate} du contrat. Les mêmes bornes sont tenues en base (migrations V1, V7, V14 et
 * V25).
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
    static final int MAINTENANCE_DESCRIPTION_MAX = 2000;
    /** {@code maxLength} de {@code OdometerReadingCreate.note} et de {@code OdometerReadingCorrectionCreate.reason}. */
    static final int ODOMETER_TEXT_MAX = 500;
    static final LocalDate MIN_DUE_DATE = LocalDate.of(1, 1, 1);
    static final LocalDate MAX_DUE_DATE = LocalDate.of(9999, 12, 31);
    static final Instant MIN_INSTANT = Instant.parse("0001-01-01T00:00:00Z");
    static final Instant MAX_INSTANT = Instant.parse("9999-12-31T23:59:59.999Z");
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

    // ---------------------------------------------------------------- entretiens réalisés (MaintenanceRecordCreate)

    /**
     * Description d'un entretien réalisé : texte libre du gestionnaire, de 1 à 2000 caractères ({@code minLength},
     * {@code maxLength} du contrat, comptés en points de code comme JSON Schema), après retrait des espaces de début et
     * de fin. Contrairement aux champs courts, tabulation et retours à la ligne sont admis (texte sur plusieurs lignes) ;
     * tout autre caractère de contrôle, dont NUL, est refusé en {@code 400} (PostgreSQL refuserait NUL en erreur
     * serveur). Le message ne recopie jamais la valeur.
     */
    static String maintenanceDescription(String value) {
        return multilineText("description", value, MAINTENANCE_DESCRIPTION_MAX, true);
    }

    /**
     * Note d'un relevé de kilométrage ({@code OdometerReadingCreate.note}) : facultative, au plus 500 caractères, mêmes
     * caractères admis que la description d'un entretien ; vide après retrait des espaces, elle est absente.
     */
    static String odometerNote(String value) {
        return multilineText("note", value, ODOMETER_TEXT_MAX, false);
    }

    /**
     * Motif d'une correction de relevé ({@code OdometerReadingCorrectionCreate.reason}) : obligatoire, de 1 à 500
     * caractères, mêmes caractères admis que la description d'un entretien.
     */
    static String correctionReason(String value) {
        return multilineText("reason", value, ODOMETER_TEXT_MAX, true);
    }

    /**
     * Texte libre sur plusieurs lignes, compté en points de code comme JSON Schema, après retrait des espaces de début
     * et de fin. Tabulation et retours à la ligne sont admis ; tout autre caractère de contrôle, dont NUL, est refusé en
     * {@code 400} (PostgreSQL refuserait NUL en erreur serveur). Le message ne recopie jamais la valeur.
     *
     * @return le texte, ou {@code null} pour un texte facultatif absent ou vide
     */
    private static String multilineText(String field, String value, int max, boolean required) {
        if (value != null && value.codePoints().anyMatch(FleetRules::isForbiddenInMultilineText)) {
            throw FleetException.invalid(field, "Le champ " + field + " contient un caractère de contrôle non autorisé.");
        }
        String text = value == null ? "" : value.strip();
        if (text.isEmpty()) {
            if (required) {
                throw FleetException.invalid(field, "Le champ " + field + " est obligatoire.");
            }
            return null;
        }
        if (text.codePointCount(0, text.length()) > max) {
            throw FleetException.invalid(field, "Le champ " + field + " dépasse " + max + " caractères.");
        }
        return text;
    }

    /**
     * Date de réalisation d'un entretien : obligatoire, tronquée à la milliseconde (ADR 0015, point 2), de l'an 1 à l'an
     * 9999 (UTC), pour rester dans ce que la base et les clients savent représenter. Aucune autre borne : le contrat ne
     * refuse ni une date ancienne ni une date à venir.
     */
    static Instant performedAt(Instant value) {
        if (value == null) {
            throw FleetException.invalid("performedAt", "Le champ performedAt est obligatoire.");
        }
        return instantInRange("performedAt", value, "La date de réalisation est hors de la plage acceptée.");
    }

    /**
     * Heure d'un relevé de kilométrage saisi au back-office ({@code OdometerReadingCreate.recordedAt}) : par défaut
     * {@code receivedAt}, l'heure de réception ; sinon tronquée à la milliseconde, de l'an 1 à l'an 9999 (UTC). Aucune
     * autre borne : le contrat ne refuse ni une heure ancienne ni une heure à venir.
     */
    static Instant recordedAt(Instant value, Instant receivedAt) {
        if (value == null) {
            return receivedAt;
        }
        return instantInRange("recordedAt", value, "L'heure du relevé est hors de la plage acceptée.");
    }

    private static Instant instantInRange(String field, Instant value, String detail) {
        Instant truncated = value.truncatedTo(ChronoUnit.MILLIS);
        if (truncated.isBefore(MIN_INSTANT) || truncated.isAfter(MAX_INSTANT)) {
            throw FleetException.invalid(field, detail);
        }
        return truncated;
    }

    /** Kilométrage saisi, obligatoire et positif ou nul ({@code minimum: 0}). */
    static long requiredOdometerKm(Long value) {
        if (value == null) {
            throw FleetException.invalid("odometerKm", "Le champ odometerKm est obligatoire.");
        }
        return odometerKm(value);
    }

    private static boolean isForbiddenInMultilineText(int codePoint) {
        return Character.getType(codePoint) == Character.CONTROL
                && codePoint != '\t'
                && codePoint != '\n'
                && codePoint != '\r';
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
