package sn.fidju.driver;

import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Règle de la note du chauffeur (préfixe {@code fidju.driver.rating}), valeurs décidées par l'ADR 0033 : ce sont des
 * valeurs de configuration du serveur, pas des paramètres d'administration. Une valeur invalide empêche le cœur de
 * démarrer, avec un message qui nomme la propriété ; la comparaison de la fenêtre avec la durée de conservation des
 * notes est faite par le module {@code safety}.
 *
 * @param minimumRatings seuil : nombre minimal de notes dans la fenêtre, au moins 1 ({@code 5} par défaut)
 * @param window fenêtre glissante de la moyenne, strictement positive ; format Spring des périodes ({@code 12m}) ou
 *     ISO ({@code P12M}) ; 12 mois par défaut
 */
@ConfigurationProperties("fidju.driver.rating")
record DriverRatingProperties(@DefaultValue("5") int minimumRatings, @DefaultValue("P12M") Period window)
        implements DriverRatingPolicy {

    static final String MINIMUM_RATINGS_PROPERTY = "fidju.driver.rating.minimum-ratings";
    static final String WINDOW_PROPERTY = "fidju.driver.rating.window";

    DriverRatingProperties {
        if (minimumRatings < 1) {
            throw new IllegalArgumentException(MINIMUM_RATINGS_PROPERTY + " doit être au moins 1.");
        }
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException(WINDOW_PROPERTY + " doit être une période strictement positive.");
        }
    }
}
