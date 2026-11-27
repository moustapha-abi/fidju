package sn.fidju.notification;

import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import sn.fidju.shared.PhoneNumber;

/**
 * Implémentation de {@link SafetyEscalationSms} : pour chaque numéro, accord de {@link SmsSendPolicy} puis remise à la
 * passerelle ({@link SmsGateway#sendSafetyEscalation}), avec le texte de {@link RideStepSmsTexts#safetyEscalation()}.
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

    SafetyEscalationSmsSender(RideStepSmsTexts texts, SmsSendPolicy policy, SmsGateway gateway) {
        this.texts = texts;
        this.policy = policy;
        this.gateway = gateway;
    }

    @Override
    public Result send(List<PhoneNumber> recipients) {
        Objects.requireNonNull(recipients, "recipients");
        String text = texts.safetyEscalation();
        int delivered = 0;
        int failed = 0;
        for (PhoneNumber recipient : recipients) {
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
        return new Result(delivered, failed);
    }
}
