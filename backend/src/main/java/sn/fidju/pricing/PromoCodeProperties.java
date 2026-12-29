package sn.fidju.pricing;

import java.time.Duration;
import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Paramètres des codes promotionnels (préfixe {@code fidju.pricing.promo-codes}).
 *
 * @param enabled saisie d'un code à l'estimation ; faux par défaut, tout code est alors refusé. L'ouvrir est un choix
 *     de configuration de chaque environnement
 * @param redemptionPhoneRetention durée au terme de laquelle le numéro du client est effacé du journal des usages
 *     ({@link PromoCodeRedemptionAnonymization}) ; 12 mois par défaut, comme les courses (ADR 0063)
 * @param maxAttempts essais de code permis à un compte par période ({@link PromoCodeAttempts}) ; 3 par défaut
 *     (décision du product owner titulaire du 29 décembre 2026, issue #818)
 * @param attemptWindow période glissante de cette limite ; 15 minutes par défaut (même décision)
 */
@ConfigurationProperties("fidju.pricing.promo-codes")
record PromoCodeProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("P12M") Period redemptionPhoneRetention,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("PT15M") Duration attemptWindow) {

    PromoCodeProperties {
        if (redemptionPhoneRetention.isZero() || redemptionPhoneRetention.isNegative()) {
            throw new IllegalArgumentException(
                    "fidju.pricing.promo-codes.redemption-phone-retention doit être strictement positive.");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("fidju.pricing.promo-codes.max-attempts doit valoir au moins 1.");
        }
        if (attemptWindow.isZero() || attemptWindow.isNegative()) {
            throw new IllegalArgumentException(
                    "fidju.pricing.promo-codes.attempt-window doit être strictement positive.");
        }
    }
}
