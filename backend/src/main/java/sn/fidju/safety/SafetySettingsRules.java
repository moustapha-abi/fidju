package sn.fidju.safety;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import sn.fidju.shared.PhoneNumber;

/**
 * Règles de saisie des paramètres d'escalade, reprises du schéma {@code SafetySettings} du contrat (3.17.0, règle 66 A
 * du product owner titulaire).
 *
 * <ul>
 *   <li>{@code acknowledgementTimeoutSeconds} : obligatoire à chaque requête, entier JSON de 1 à 2 147 483 647 (int32) ;
 *       aucune valeur n'est fixée par le contrat ni par le code ;
 *   <li>{@code escalationPhoneNumbers} : obligatoire, tableau de 1 à 3 numéros au format {@code PhoneNumber}
 *       ({@code +221} suivi de 9 chiffres), sans doublon.
 * </ul>
 *
 * <p>Tout refus est un {@code 400 VALIDATION_ERROR} dont le texte est fixe : la valeur refusée n'est jamais recopiée
 * (un numéro est une donnée personnelle). Le champ en cause se lit dans {@code errors[0].field}, avec la position du
 * numéro en cause ({@code escalationPhoneNumbers[1]}), qui n'est pas une donnée personnelle.
 */
final class SafetySettingsRules {

    static final String TIMEOUT_FIELD = "acknowledgementTimeoutSeconds";
    static final String PHONES_FIELD = "escalationPhoneNumbers";

    static final int MIN_TIMEOUT_SECONDS = 1;
    static final int MIN_PHONE_NUMBERS = 1;

    /** Règle 66 A : au plus trois destinataires. */
    static final int MAX_PHONE_NUMBERS = 3;

    private SafetySettingsRules() {}

    /**
     * Saisie lue telle qu'elle est écrite dans le corps JSON, sans conversion ni arrondi.
     *
     * @param timeout valeur du délai ({@code null} si le champ est absent)
     * @param phoneNumbers valeur de la liste ({@code null} si le champ est absent)
     * @throws SafetyException {@code VALIDATION_ERROR} avec le nom du champ ; le délai est contrôlé en premier
     */
    static SafetyEscalationSettings settings(JsonNode timeout, JsonNode phoneNumbers) {
        int timeoutSeconds = timeout(timeout);
        return new SafetyEscalationSettings(timeoutSeconds, phones(phoneNumbers));
    }

    /** Forme canonique de la requête pour l'empreinte d'idempotence (hachée, jamais écrite ni journalisée). */
    static String fingerprint(SafetyEscalationSettings settings) {
        return settings.acknowledgementTimeoutSeconds() + ":"
                + String.join(",", settings.phoneNumbers().stream().map(PhoneNumber::value).toList());
    }

    private static int timeout(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            throw SafetyException.invalid(TIMEOUT_FIELD, "Le champ " + TIMEOUT_FIELD + " est obligatoire.");
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < MIN_TIMEOUT_SECONDS) {
            throw SafetyException.invalid(
                    TIMEOUT_FIELD, "Le champ " + TIMEOUT_FIELD + " doit être un nombre entier, au moins 1.");
        }
        return value.intValue();
    }

    private static List<PhoneNumber> phones(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            throw SafetyException.invalid(PHONES_FIELD, "Le champ " + PHONES_FIELD + " est obligatoire.");
        }
        if (!value.isArray()) {
            throw SafetyException.invalid(PHONES_FIELD, "Le champ " + PHONES_FIELD + " doit être une liste de numéros.");
        }
        if (value.size() < MIN_PHONE_NUMBERS || value.size() > MAX_PHONE_NUMBERS) {
            throw SafetyException.invalid(
                    PHONES_FIELD,
                    "Le champ " + PHONES_FIELD + " doit porter de " + MIN_PHONE_NUMBERS + " à " + MAX_PHONE_NUMBERS
                            + " numéros.");
        }
        List<PhoneNumber> numbers = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int index = 0; index < value.size(); index++) {
            JsonNode element = value.get(index);
            String text = element.isTextual() ? element.textValue() : null;
            if (!PhoneNumber.isValid(text)) {
                throw SafetyException.invalid(
                        PHONES_FIELD + "[" + index + "]",
                        "Chaque numéro doit être au format +221 suivi de 9 chiffres.");
            }
            if (!seen.add(text)) {
                throw SafetyException.invalid(PHONES_FIELD, "La liste " + PHONES_FIELD + " ne doit pas répéter un numéro.");
            }
            numbers.add(PhoneNumber.of(text));
        }
        return List.copyOf(numbers);
    }
}
