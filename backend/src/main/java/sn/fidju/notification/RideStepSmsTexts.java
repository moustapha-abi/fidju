package sn.fidju.notification;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.PropertyResourceBundle;
import java.util.ResourceBundle;
import org.springframework.stereotype.Component;
import sn.fidju.ride.RideStatus;

/**
 * Textes des SMS de secours des étapes d'une course et du SMS d'escalade d'une alerte de sécurité, lus dans {@code notification/sms-messages.properties} (français
 * seul, ADR 0057). Deux étapes seulement : {@code ACCEPTEE} et {@code SUR_PLACE} (L1-NOT-01) ; {@code TERMINEE} n'a pas
 * de SMS. Le SMS d'escalade ({@code safety.escalation}, L1-SAF-01, partie 2b-2b) est un texte fixe, sans position ni
 * donnée personnelle. Chaque texte est contrôlé à la lecture avec {@link SmsAlphabet} (sans accent, GSM de base, 160 caractères au
 * plus) : un texte hors alphabet est un défaut du fichier et empêche le démarrage. Aucun texte ne porte de donnée
 * personnelle.
 */
@Component
final class RideStepSmsTexts {

    static final String RESOURCE = "/notification/sms-messages.properties";

    static final String SAFETY_ESCALATION_KEY = "safety.escalation";
    static final String SAFETY_ESCALATION_FLEET_KEY = "safety.escalation.fleet";
    static final String FLEET_NUMBER_PLACEHOLDER = "{fleetNumber}";

    private final ResourceBundle bundle;

    RideStepSmsTexts() {
        try (InputStream stream = RideStepSmsTexts.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Textes des SMS de secours introuvables.");
            }
            bundle = new PropertyResourceBundle(new InputStreamReader(stream, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Textes des SMS de secours illisibles.");
        }
        for (RideStatus status : new RideStatus[] {RideStatus.ACCEPTEE, RideStatus.SUR_PLACE}) {
            try {
                SmsAlphabet.requireSendable(bundle.getString(key(status)));
            } catch (IllegalArgumentException e) {
                // Le message de l'alphabet ne cite que la position et le point de code, jamais le texte.
                throw new IllegalStateException("Texte du SMS de secours " + status + " : " + e.getMessage());
            }
        }
        try {
            SmsAlphabet.requireSendable(bundle.getString(SAFETY_ESCALATION_KEY));
            String withFleet = bundle.getString(SAFETY_ESCALATION_FLEET_KEY);
            if (!withFleet.contains(FLEET_NUMBER_PLACEHOLDER)) {
                throw new IllegalStateException("Texte du SMS d'escalade avec numéro de flotte : emplacement absent.");
            }
            // Le gabarit, une fois l'emplacement remplacé par un numéro d'un caractère, doit tenir dans un SMS.
            SmsAlphabet.requireSendable(withFleet.replace(FLEET_NUMBER_PLACEHOLDER, "1"));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Texte du SMS d'escalade : " + e.getMessage());
        }
    }

    /** Vrai si le passage dans ce statut peut envoyer un SMS de secours. */
    static boolean sendsSms(RideStatus status) {
        return status == RideStatus.ACCEPTEE || status == RideStatus.SUR_PLACE;
    }

    /** Texte du statut, vide pour un statut sans SMS. */
    Optional<String> forStatus(RideStatus status) {
        return sendsSms(status) ? Optional.of(bundle.getString(key(status))) : Optional.empty();
    }

    /** Texte du SMS d'escalade d'une alerte de sécurité non accusée, sans numéro de flotte. */
    String safetyEscalation() {
        return bundle.getString(SAFETY_ESCALATION_KEY);
    }

    /**
     * Texte du SMS d'escalade avec le numéro de flotte du tricycle, ou {@link #safetyEscalation()} si le numéro est
     * absent, vide, hors de l'alphabet des SMS ({@link SmsAlphabet}) ou si le texte dépasserait 160 caractères. Le numéro
     * est une saisie du gestionnaire : il n'entre dans le texte qu'après ce contrôle. Un numéro qui contient un caractère
     * de contrôle (saut de ligne, retour chariot, échappement…) est aussi écarté : l'alphabet des SMS admet le saut de
     * ligne et le retour chariot, qui casseraient la phrase du texte validé.
     */
    String safetyEscalation(String fleetNumber) {
        if (fleetNumber == null || fleetNumber.isBlank()) {
            return safetyEscalation();
        }
        if (fleetNumber.strip().chars().anyMatch(Character::isISOControl)) {
            return safetyEscalation();
        }
        String text = bundle.getString(SAFETY_ESCALATION_FLEET_KEY).replace(FLEET_NUMBER_PLACEHOLDER, fleetNumber.strip());
        return SmsAlphabet.isSendable(text) ? text : safetyEscalation();
    }

    /** Vrai si {@link #safetyEscalation(String)} porte le numéro de flotte donné. */
    boolean safetyEscalationCarries(String fleetNumber) {
        return fleetNumber != null && !fleetNumber.isBlank() && !safetyEscalation(fleetNumber).equals(safetyEscalation());
    }

    private static String key(RideStatus status) {
        return "ride." + status.name();
    }
}
