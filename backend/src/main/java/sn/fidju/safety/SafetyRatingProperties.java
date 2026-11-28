package sn.fidju.safety;

import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Conservation des notes et commentaires (préfixe {@code fidju.safety.ratings}) : 12 mois après leur enregistrement
 * (politique de confidentialité publiée, PR #92 ; ADR 0033). Valeur de configuration du serveur, pas un paramètre
 * d'administration. Strictement positive ; sinon le cœur ne démarre pas, avec un message qui nomme la propriété. La
 * fenêtre de calcul de la note du chauffeur ne doit jamais dépasser cette durée : {@link SafetyRatingRetention}.
 *
 * <p>La purge nocturne qui applique cette durée n'est pas dans la partie 1 de L1-SAF-02.
 *
 * @param retention durée de conservation d'une note après son enregistrement ; format Spring des périodes ({@code 12m})
 *     ou ISO ({@code P12M}) ; 12 mois par défaut
 */
@ConfigurationProperties("fidju.safety.ratings")
record SafetyRatingProperties(@DefaultValue("P12M") Period retention) {

    static final String RETENTION_PROPERTY = "fidju.safety.ratings.retention";

    SafetyRatingProperties {
        if (retention == null || retention.isZero() || retention.isNegative()) {
            throw new IllegalArgumentException(RETENTION_PROPERTY + " doit être une période strictement positive.");
        }
    }
}
