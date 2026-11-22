package sn.fidju.dispatch;

import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Conservation des propositions de course closes (préfixe {@code fidju.dispatch.offers}), voir
 * {@link DispatchOfferPurge}. Valeur par défaut : 3 mois, décision du product owner titulaire du 21 novembre 2026,
 * Q3 = A, PR #364 (« {@code dispatch_offers} est conservée 3 mois puis supprimée »). Réglable ; une valeur nulle,
 * négative ou zéro empêche le cœur de démarrer, avec un message qui nomme la propriété.
 *
 * @param retention durée de conservation d'une proposition close après sa clôture ({@code closed_at}) ; format
 *     Spring des périodes ({@code P3M}, ou {@code 3m} pour 3 mois)
 */
@ConfigurationProperties("fidju.dispatch.offers")
record DispatchOfferRetentionProperties(@DefaultValue("P3M") Period retention) {

    DispatchOfferRetentionProperties {
        if (retention == null || retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException(
                    "fidju.dispatch.offers.retention doit être une durée strictement positive, reçu : " + retention);
        }
    }
}
