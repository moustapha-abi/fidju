package sn.fidju.safety;

import java.util.List;
import sn.fidju.shared.PhoneNumber;

/**
 * Paramètres d'escalade des alertes de sécurité en vigueur (L1-SAF-01), tels que les lit l'API publique du module
 * ({@link SafetyEscalationSettingsService}).
 *
 * <p>Les numéros sont une donnée personnelle : {@link PhoneNumber#toString()} les masque, si bien que
 * {@link #toString()} de cet enregistrement n'en montre aucun en clair. Le numéro complet ne s'obtient que par
 * {@link PhoneNumber#value()}, pour l'envoi du SMS.
 *
 * @param acknowledgementTimeoutSeconds délai sans accusé de réception au-delà duquel le SMS d'escalade part, au moins 1
 * @param phoneNumbers destinataires, de 1 à 3, sans doublon, dans l'ordre saisi
 */
public record SafetyEscalationSettings(int acknowledgementTimeoutSeconds, List<PhoneNumber> phoneNumbers) {

    public SafetyEscalationSettings {
        phoneNumbers = List.copyOf(phoneNumbers);
    }
}
