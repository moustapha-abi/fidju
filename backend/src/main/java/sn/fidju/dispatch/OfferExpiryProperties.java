package sn.fidju.dispatch;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Paramètre technique de l'expiration des propositions (préfixe {@code fidju.dispatch.offer-expiry}).
 *
 * <p>Ce n'est pas une règle métier : le délai de réponse du chauffeur est le paramètre d'administration
 * {@link DispatchSettings#offerTimeoutSeconds()}. L'intervalle ci-dessous est la cadence à laquelle le cœur cherche les
 * propositions échues ; une proposition est donc close au plus tard un intervalle après son échéance.
 *
 * @param interval pause entre deux recherches de propositions échues, strictement positive
 */
@ConfigurationProperties("fidju.dispatch.offer-expiry")
record OfferExpiryProperties(@DefaultValue("5s") Duration interval) {

    OfferExpiryProperties {
        if (interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException("fidju.dispatch.offer-expiry.interval doit être strictement positif.");
        }
    }
}
