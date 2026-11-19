package sn.fidju.dispatch;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Règles de saisie des paramètres d'attribution, reprises du schéma {@code DispatchSettings} du contrat : chacun des
 * trois champs est obligatoire, entier JSON, de 1 à 2 147 483 647 (int32, minimum 1).
 */
final class DispatchSettingsRules {

    static final String RADIUS_FIELD = "searchRadiusMeters";
    static final String TIMEOUT_FIELD = "offerTimeoutSeconds";
    static final String ATTEMPTS_FIELD = "maxAttempts";

    private DispatchSettingsRules() {}

    /**
     * Valeur d'un champ lue telle qu'elle est écrite dans le corps JSON. Absent, {@code null}, décimal (même
     * {@code 5.0}), texte, booléen, inférieur à 1 ou au-delà d'un entier 32 bits : refusé, sans conversion ni arrondi.
     *
     * @throws DispatchException {@code VALIDATION_ERROR} avec le nom du champ
     */
    static int positiveInt(String field, JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            throw DispatchException.invalid(field, "Le champ " + field + " est obligatoire.");
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1) {
            throw DispatchException.invalid(
                    field, "Le champ " + field + " doit être un nombre entier, au moins 1.");
        }
        return value.intValue();
    }

    /** Les trois champs ensemble : le premier invalide, dans l'ordre du schéma, est celui qui est signalé. */
    static DispatchSettings settings(JsonNode radius, JsonNode timeout, JsonNode attempts) {
        return new DispatchSettings(
                positiveInt(RADIUS_FIELD, radius),
                positiveInt(TIMEOUT_FIELD, timeout),
                positiveInt(ATTEMPTS_FIELD, attempts));
    }
}
