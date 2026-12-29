package sn.fidju.pricing;

import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Paramètres des codes promotionnels (préfixe {@code fidju.pricing.promo-codes}).
 *
 * @param enabled saisie d'un code à l'estimation ; faux par défaut, tant que le module {@code ride} n'enregistre pas
 *     l'usage à la création de la course : tout code est alors refusé
 * @param redemptionPhoneRetention durée au terme de laquelle le numéro du client est effacé du journal des usages
 *     ({@link PromoCodeRedemptionAnonymization}) ; 12 mois par défaut, comme les courses (ADR 0063)
 */
@ConfigurationProperties("fidju.pricing.promo-codes")
record PromoCodeProperties(
        @DefaultValue("false") boolean enabled, @DefaultValue("P12M") Period redemptionPhoneRetention) {

    PromoCodeProperties {
        if (redemptionPhoneRetention.isZero() || redemptionPhoneRetention.isNegative()) {
            throw new IllegalArgumentException(
                    "fidju.pricing.promo-codes.redemption-phone-retention doit être strictement positive.");
        }
    }
}
