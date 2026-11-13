package sn.fidju.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import sn.fidju.shared.PhoneNumber;

/**
 * Politique du faux fournisseur ({@code provider=fake}, valeur par défaut de tous les profils tant que l'adaptateur
 * n'existe pas) : il n'envoie rien, rien à ménager.
 */
@Component
@ConditionalOnProperty(prefix = "fidju.notification.sms", name = "provider", havingValue = "fake", matchIfMissing = true)
class UnrestrictedSmsSendPolicy implements SmsSendPolicy {

    @Override
    public void authorize(PhoneNumber recipient) {
        // Faux fournisseur : aucune restriction.
    }
}
