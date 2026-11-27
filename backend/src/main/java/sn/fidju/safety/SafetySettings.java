package sn.fidju.safety;

import java.util.List;
import sn.fidju.shared.PhoneNumber;

/**
 * Paramètres d'escalade en vigueur (schéma {@code SafetySettings} du contrat), réponse de {@code getSafetySettings} et
 * de {@code updateSafetySettings}. Les numéros sont rendus en clair à l'administrateur et à l'opérateur qui les
 * consultent (rôles du contrat) ; cette réponse n'est jamais journalisée.
 *
 * @param acknowledgementTimeoutSeconds délai sans accusé de réception, au moins 1
 * @param escalationPhoneNumbers destinataires du SMS d'escalade, de 1 à 3
 */
record SafetySettings(int acknowledgementTimeoutSeconds, List<String> escalationPhoneNumbers) {

    static SafetySettings of(SafetyEscalationSettings settings) {
        return new SafetySettings(
                settings.acknowledgementTimeoutSeconds(),
                settings.phoneNumbers().stream().map(PhoneNumber::value).toList());
    }

    /** Aucun numéro en clair dans une trace : le nombre seulement. */
    @Override
    public String toString() {
        return "SafetySettings[acknowledgementTimeoutSeconds=" + acknowledgementTimeoutSeconds + ", numbers="
                + escalationPhoneNumbers.size() + "]";
    }
}
