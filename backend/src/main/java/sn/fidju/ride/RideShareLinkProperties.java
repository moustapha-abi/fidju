package sn.fidju.ride;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Liens de partage du trajet (préfixe {@code fidju.ride.share-link}, L1-RID-04).
 *
 * <p>La durée de validité est décidée (2 heures, product owner titulaire, 28 décembre 2026). L'adresse de la page
 * (question 134 du contrat) et les plafonds (question 130) ne le sont pas : sans valeur par défaut, et tant que les
 * quatre ne sont pas tous saisis, aucun lien n'est créé ({@link #missing()}).
 *
 * @param validity durée de validité d'un lien depuis sa création
 * @param urlTemplate adresse publique de la page, {@code https://}, avec l'emplacement {@code {token}} une seule fois
 * @param maxLinksPerRide nombre maximal de liens créés pour une course pendant {@code limitWindow}
 * @param maxLinksPerPassenger nombre maximal de liens créés par un passager pendant {@code limitWindow}
 * @param limitWindow fenêtre glissante des deux plafonds
 * @param afterRideEnd durée pendant laquelle un lien rend encore le statut après le passage de la course à
 *     {@code TERMINEE} ou à {@code ANNULEE} (15 minutes, décidées)
 */
@ConfigurationProperties("fidju.ride.share-link")
record RideShareLinkProperties(
        @DefaultValue("2h") Duration validity,
        String urlTemplate,
        Integer maxLinksPerRide,
        Integer maxLinksPerPassenger,
        Duration limitWindow,
        @DefaultValue("15m") Duration afterRideEnd) {

    static final String TOKEN_PLACEHOLDER = "{token}";

    private static final String PREFIX = "fidju.ride.share-link.";

    RideShareLinkProperties {
        requirePositive(validity, "validity");
        requirePositive(afterRideEnd, "after-ride-end");
        urlTemplate = urlTemplate == null || urlTemplate.isBlank() ? null : urlTemplate.strip();
        if (urlTemplate != null) {
            int first = urlTemplate.indexOf(TOKEN_PLACEHOLDER);
            if (!urlTemplate.startsWith("https://")
                    || first < 0
                    || first != urlTemplate.lastIndexOf(TOKEN_PLACEHOLDER)) {
                throw new IllegalArgumentException(
                        PREFIX + "url-template doit commencer par https:// et porter {token} une seule fois.");
            }
        }
        if (maxLinksPerRide != null && maxLinksPerRide < 1) {
            throw new IllegalArgumentException(PREFIX + "max-links-per-ride doit être au moins 1.");
        }
        if (maxLinksPerPassenger != null && maxLinksPerPassenger < 1) {
            throw new IllegalArgumentException(PREFIX + "max-links-per-passenger doit être au moins 1.");
        }
        if (limitWindow != null) {
            requirePositive(limitWindow, "limit-window");
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(PREFIX + name + " doit être une durée strictement positive.");
        }
    }

    /** Propriétés sans valeur qui ferment la création des liens ; vide quand elle est ouverte. */
    List<String> missing() {
        List<String> missing = new ArrayList<>();
        if (urlTemplate == null) {
            missing.add(PREFIX + "url-template");
        }
        if (maxLinksPerRide == null) {
            missing.add(PREFIX + "max-links-per-ride");
        }
        if (maxLinksPerPassenger == null) {
            missing.add(PREFIX + "max-links-per-passenger");
        }
        if (limitWindow == null) {
            missing.add(PREFIX + "limit-window");
        }
        return missing;
    }

    String url(String token) {
        return urlTemplate.replace(TOKEN_PLACEHOLDER, token);
    }
}
