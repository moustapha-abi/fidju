package sn.fidju.pricing;

import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.shared.PhoneNumber;

/**
 * Vérification d'un code promotionnel saisi à l'estimation ({@code createPriceEstimate}, L1-PRC-02). Interne au module.
 *
 * <p>Dans l'ordre : saisie ouverte, code connu, actif et dans sa période ({@code 422 PROMO_CODE_INVALID}) ; usages
 * restants au total ({@code 422 PROMO_CODE_EXHAUSTED}) ; usages restants pour ce passager ({@code 422
 * PROMO_CODE_PASSENGER_LIMIT_REACHED}). Rien n'est écrit : l'usage est compté à la création de la course, après une
 * nouvelle vérification ({@link PromoCodeRedemptions}). Ni le code ni le numéro n'est journalisé.
 */
@Component
class PromoCodeVerification {

    static final String INVALID_DETAIL = "Code promotionnel inconnu, inactif ou hors de sa période de validité.";
    static final String EXHAUSTED_DETAIL = "Ce code promotionnel a atteint son nombre d'utilisations.";
    static final String PASSENGER_LIMIT_DETAIL =
            "Ce code promotionnel a déjà été utilisé le nombre de fois permis pour ce passager.";

    private final PromoCodeStore codes;
    private final PromoCodeRedemptionStore redemptions;
    private final PromoCodeProperties properties;

    PromoCodeVerification(
            PromoCodeStore codes, PromoCodeRedemptionStore redemptions, PromoCodeProperties properties) {
        this.codes = codes;
        this.redemptions = redemptions;
        this.properties = properties;
    }

    /** Code accepté et réduction accordée, en XOF. */
    record Applied(StoredEstimate.Promo promo, long discountXof) {}

    /**
     * @param value code tel qu'il a été saisi, casse indifférente
     * @param passengerUserId compte du passager (app), ou {@code null}
     * @param customerPhone numéro du client (opérateur), ou {@code null}
     * @throws PricingException refus du code, sans recopier la valeur saisie
     */
    Applied verify(String value, UUID passengerUserId, PhoneNumber customerPhone, long priceXof, Instant now) {
        PromoCode code = find(value, now);
        if (PromoCodeRules.isExhausted(code)) {
            throw PricingException.rejected(PricingErrorCode.PROMO_CODE_EXHAUSTED, EXHAUSTED_DETAIL);
        }
        if (PromoCodeRules.passengerLimitReached(
                code, redemptions.countApplied(code.id(), passengerUserId, customerPhone))) {
            throw PricingException.rejected(
                    PricingErrorCode.PROMO_CODE_PASSENGER_LIMIT_REACHED, PASSENGER_LIMIT_DETAIL);
        }
        return new Applied(
                new StoredEstimate.Promo(code.id(), code.code()), PromoCodeRules.discountXof(code, priceXof));
    }

    private PromoCode find(String value, Instant now) {
        if (properties.enabled() && PromoCodeRules.isCode(value)) {
            var found = codes.findByCode(PromoCodeRules.normalize(value))
                    .map(PromoCodeStore.Row::promoCode)
                    .filter(code -> PromoCodeRules.isRunning(code, now));
            if (found.isPresent()) {
                return found.get();
            }
        }
        throw PricingException.rejected(PricingErrorCode.PROMO_CODE_INVALID, INVALID_DETAIL);
    }
}
