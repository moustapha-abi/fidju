package sn.fidju.notification;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import sn.fidju.shared.PhoneNumber;

/**
 * Implémentation de {@link SafetyEscalationSms} : pour chaque numéro, accord de {@link SmsSendPolicy} puis remise à la
 * passerelle ({@link SmsGateway#sendSafetyEscalation}), avec le texte de {@link RideStepSmsTexts#safetyEscalation(String)} (numéro de flotte contrôlé, ou texte sans numéro).
 *
 * <p>Un échec n'arrête pas les envois suivants : refus de la politique ou panne du fournisseur
 * ({@link SmsDeliveryException}, déjà journalisés sans le numéro en clair), erreur inattendue (garde-fou, journalisée par
 * sa seule classe, sans message qui pourrait citer le numéro ou le texte). Aucune nouvelle tentative ici : l'appelant
 * décide de la suite d'après le compte rendu.
 *
 * <p>Le journal ne reçoit que des nombres : jamais le numéro, le texte ni une alerte.
 */
@Component
class SafetyEscalationSmsSender implements SafetyEscalationSms {

    private static final Logger log = LoggerFactory.getLogger(SafetyEscalationSmsSender.class);

    private final RideStepSmsTexts texts;
    private final SmsSendPolicy policy;
    private final SmsGateway gateway;
    private final Clock clock;

    SafetyEscalationSmsSender(RideStepSmsTexts texts, SmsSendPolicy policy, SmsGateway gateway, Clock clock) {
        this.texts = texts;
        this.policy = policy;
        this.gateway = gateway;
        this.clock = clock;
    }

    @Override
    public Result send(List<PhoneNumber> recipients, String fleetNumber, Duration budget) {
        Objects.requireNonNull(recipients, "recipients");
        Objects.requireNonNull(budget, "budget");
        // Le numéro de flotte est une saisie : il n'entre dans le texte qu'une fois contrôlé (alphabet, 160 caractères).
        String text = texts.safetyEscalation(fleetNumber);
        boolean omitted = fleetNumber != null && !fleetNumber.isBlank() && !texts.safetyEscalationCarries(fleetNumber);
        Instant limit = clock.instant().plus(budget);
        int delivered = 0;
        int failed = 0;
        for (PhoneNumber recipient : recipients) {
            if (!clock.instant().isBefore(limit)) {
                // Budget écoulé : aucun nouvel envoi, pour borner la durée du verrou tenu par l'appelant.
                failed++;
                continue;
            }
            try {
                policy.authorize(recipient);
                gateway.sendSafetyEscalation(recipient, text);
                delivered++;
            } catch (SmsDeliveryException e) {
                failed++;
            } catch (RuntimeException e) {
                failed++;
                log.warn("SMS d'escalade : un envoi a échoué, erreur inattendue ({}).", e.getClass().getSimpleName());
            }
        }
        log.info("SMS d'escalade : {} remis à la passerelle, {} en échec.", delivered, failed);
        return new Result(delivered, failed, omitted);
    }
}
