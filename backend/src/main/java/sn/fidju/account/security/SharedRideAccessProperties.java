package sn.fidju.account.security;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Limite de débit de {@code getSharedRide} par adresse IP (préfixe {@code fidju.anonymous-access.shared-ride}).
 *
 * <p><strong>Aucune valeur par défaut</strong> : le contrat prévoit un {@code 429} sans fixer de seuil. Sans les deux
 * valeurs, la route reste <strong>fermée</strong> ({@code 429 RATE_LIMITED} sans {@code Retry-After}), jamais ouverte
 * sans limite.
 *
 * @param perIpLimit appels admis par adresse IP et par fenêtre (au moins 1)
 * @param perIpWindow durée de la fenêtre (strictement positive)
 */
@ConfigurationProperties("fidju.anonymous-access.shared-ride")
record SharedRideAccessProperties(Integer perIpLimit, Duration perIpWindow) {

    static final String PREFIX = "fidju.anonymous-access.shared-ride.";

    SharedRideAccessProperties {
        if (perIpLimit != null && perIpLimit < 1) {
            throw new IllegalArgumentException(PREFIX + "per-ip-limit doit être au moins 1, reçu : " + perIpLimit);
        }
        if (perIpWindow != null && (perIpWindow.isNegative() || perIpWindow.isZero())) {
            throw new IllegalArgumentException(
                    PREFIX + "per-ip-window doit être une durée strictement positive, reçu : " + perIpWindow);
        }
    }

    boolean isComplete() {
        return perIpLimit != null && perIpWindow != null;
    }

    /** Noms complets des propriétés non renseignées. */
    List<String> missing() {
        List<String> names = new ArrayList<>();
        if (perIpLimit == null) {
            names.add(PREFIX + "per-ip-limit");
        }
        if (perIpWindow == null) {
            names.add(PREFIX + "per-ip-window");
        }
        return names;
    }
}
