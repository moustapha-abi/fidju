package sn.fidju.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import sn.fidju.ride.RideShareLinkSms;
import sn.fidju.shared.PhoneNumber;

/**
 * SMS du lien de partage du trajet ({@link RideShareLinkSms}, L1-RID-04) : accord de {@link SmsSendPolicy}, puis remise
 * à la passerelle.
 *
 * <p>Le texte n'est pas encore décidé (question 132 du contrat) : {@code fidju.notification.sms.share-link-text}, sans
 * valeur par défaut, avec l'emplacement {@code {url}} une seule fois, sans accent (ADR 0062). Sans lui, aucun SMS de
 * partage ne part ({@code smsSent: false}). Un texte invalide empêche le démarrage. Un SMS qui dépasserait 160
 * caractères une fois l'adresse insérée n'est pas envoyé.
 *
 * <p>Journaux : ni texte, ni adresse du lien, ni numéro en clair.
 */
@Component
class RideShareLinkSmsSender implements RideShareLinkSms {

    private static final Logger log = LoggerFactory.getLogger(RideShareLinkSmsSender.class);

    static final String TEXT_PROPERTY = "fidju.notification.sms.share-link-text";
    static final String URL_PLACEHOLDER = "{url}";

    /** Texte configuré, ou {@code null}. */
    private final String template;

    private final SmsSendPolicy policy;
    private final SmsGateway gateway;

    RideShareLinkSmsSender(
            @Value("${" + TEXT_PROPERTY + ":}") String template, SmsSendPolicy policy, SmsGateway gateway) {
        this.template = template.isBlank() ? null : template.strip();
        this.policy = policy;
        this.gateway = gateway;
        if (this.template == null) {
            log.warn("{} n'est pas configuré : aucun SMS de partage du trajet ne sera envoyé.", TEXT_PROPERTY);
            return;
        }
        int first = this.template.indexOf(URL_PLACEHOLDER);
        if (first < 0
                || first != this.template.lastIndexOf(URL_PLACEHOLDER)
                || !SmsAlphabet.isSendable(this.template.replace(URL_PLACEHOLDER, "x"))) {
            throw new IllegalStateException(
                    TEXT_PROPERTY + " doit porter {url} une seule fois, sans accent, en 160 caractères au plus.");
        }
    }

    @Override
    public boolean send(PhoneNumber recipient, String url) {
        if (template == null) {
            return false;
        }
        String text = template.replace(URL_PLACEHOLDER, url);
        if (!SmsAlphabet.isSendable(text)) {
            log.warn("SMS de partage non envoyé : texte hors de l'alphabet ou trop long avec l'adresse du lien.");
            return false;
        }
        try {
            policy.authorize(recipient);
            gateway.sendRideShareLink(recipient, text);
            return true;
        } catch (SmsDeliveryException e) {
            return false;
        } catch (RuntimeException e) {
            // Classe seule : le message pourrait citer le numéro ou le texte.
            log.warn("SMS de partage non envoyé, erreur inattendue ({}).", e.getClass().getSimpleName());
            return false;
        }
    }
}
