package sn.fidju.account.security;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Limite de débit des appels sans compte (préfixe {@code fidju.anonymous-access}), pour {@code createPriceEstimate} et
 * {@code listLandmarks} (ADR 0061, décision 3 ; ADR 0063, décision 7 ; question 51 du contrat).
 *
 * <p><strong>Aucune valeur par défaut</strong> : les seuils et les fenêtres restent à fixer par le product owner. Une
 * opération dont les quatre valeurs ne sont pas toutes renseignées reste <strong>fermée</strong> : l'appel sans jeton y
 * reçoit {@code 401 UNAUTHENTICATED}, comme avant l'ouverture, jamais un accès sans limite. Le cœur démarre dans ce cas,
 * avec un avertissement. Seul le profil {@code dev} fixe des valeurs d'essai.
 *
 * @param priceEstimate limites de {@code createPriceEstimate} (préfixe {@code price-estimate})
 * @param landmarks limites de {@code listLandmarks} (préfixe {@code landmarks})
 */
@ConfigurationProperties("fidju.anonymous-access")
record AnonymousAccessProperties(@DefaultValue Limits priceEstimate, @DefaultValue Limits landmarks) {

    AnonymousAccessProperties {
        priceEstimate = priceEstimate == null ? Limits.EMPTY : priceEstimate;
        landmarks = landmarks == null ? Limits.EMPTY : landmarks;
    }

    Limits of(AnonymousOperation operation) {
        return operation == AnonymousOperation.PRICE_ESTIMATE ? priceEstimate : landmarks;
    }

    /** Préfixe de configuration d'une opération, pour les messages. */
    static String prefix(AnonymousOperation operation) {
        return operation == AnonymousOperation.PRICE_ESTIMATE
                ? "fidju.anonymous-access.price-estimate"
                : "fidju.anonymous-access.landmarks";
    }

    /**
     * Seuils et fenêtres d'une opération : un compteur par adresse IP et un compteur global.
     *
     * @param perIpLimit nombre d'appels admis par adresse IP et par fenêtre (au moins 1)
     * @param perIpWindow durée de la fenêtre par adresse IP (strictement positive)
     * @param globalLimit nombre d'appels admis au total, toutes adresses confondues, par fenêtre (au moins 1)
     * @param globalWindow durée de la fenêtre globale (strictement positive)
     */
    record Limits(Integer perIpLimit, Duration perIpWindow, Integer globalLimit, Duration globalWindow) {

        static final Limits EMPTY = new Limits(null, null, null, null);

        Limits {
            requireAtLeastOne("per-ip-limit", perIpLimit);
            requireAtLeastOne("global-limit", globalLimit);
            requirePositive("per-ip-window", perIpWindow);
            requirePositive("global-window", globalWindow);
        }

        /** Vrai si les quatre valeurs sont renseignées : seule condition d'ouverture de l'opération. */
        boolean isComplete() {
            return perIpLimit != null && perIpWindow != null && globalLimit != null && globalWindow != null;
        }

        /** Noms des propriétés non renseignées (sans le préfixe). */
        List<String> missing() {
            List<String> names = new ArrayList<>();
            if (perIpLimit == null) {
                names.add("per-ip-limit");
            }
            if (perIpWindow == null) {
                names.add("per-ip-window");
            }
            if (globalLimit == null) {
                names.add("global-limit");
            }
            if (globalWindow == null) {
                names.add("global-window");
            }
            return names;
        }

        private static void requireAtLeastOne(String name, Integer value) {
            if (value != null && value < 1) {
                throw new IllegalArgumentException(
                        "fidju.anonymous-access.*." + name + " doit être au moins 1, reçu : " + value);
            }
        }

        private static void requirePositive(String name, Duration value) {
            if (value != null && (value.isNegative() || value.isZero())) {
                throw new IllegalArgumentException(
                        "fidju.anonymous-access.*." + name + " doit être une durée strictement positive, reçu : "
                                + value);
            }
        }
    }
}
