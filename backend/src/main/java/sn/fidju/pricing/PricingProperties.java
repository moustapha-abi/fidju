package sn.fidju.pricing;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Paramètres du module (préfixe {@code fidju.pricing}).
 *
 * @param estimateValidity durée de validité d'une estimation du prix ({@code createPriceEstimate} : « durée de validité
 *     paramétrée, configuration serveur »). <strong>Aucune valeur par défaut</strong> : la valeur reste à fixer par le
 *     product owner (issue #117). Absente, le cœur démarre (avertissement au démarrage) mais toute estimation échoue
 *     en erreur serveur, sans rien écrire ; présente, elle doit être strictement positive, sinon le cœur ne démarre
 *     pas. Seuls le profil {@code dev} et les tests en fixent une, comme valeur d'essai.
 */
@ConfigurationProperties("fidju.pricing")
record PricingProperties(Duration estimateValidity) {

    static final String ESTIMATE_VALIDITY = "fidju.pricing.estimate-validity";

    PricingProperties {
        if (estimateValidity != null && (estimateValidity.isNegative() || estimateValidity.isZero())) {
            throw new IllegalArgumentException(
                    ESTIMATE_VALIDITY + " doit être une durée strictement positive, reçu : " + estimateValidity);
        }
    }

    /** Vrai si la durée de validité est configurée. */
    boolean hasEstimateValidity() {
        return estimateValidity != null;
    }

    /**
     * Durée de validité d'une estimation.
     *
     * @throws IllegalStateException si elle n'est pas configurée (erreur serveur : aucune valeur n'est inventée)
     */
    Duration requiredEstimateValidity() {
        if (estimateValidity == null) {
            throw new IllegalStateException(ESTIMATE_VALIDITY + " n'est pas configurée : estimation du prix impossible.");
        }
        return estimateValidity;
    }
}
