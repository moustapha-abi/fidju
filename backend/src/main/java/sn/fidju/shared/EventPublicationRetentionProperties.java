package sn.fidju.shared;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Sort des livraisons d'événements restées incomplètes au registre de publications (préfixe {@code fidju.events}), voir
 * {@link EventPublicationResubmission}. Valeurs par défaut fixées par la décision du product owner du 1er novembre 2026
 * (option A) : alerte à 5 minutes, réessais pendant 1 heure, suppression à 30 jours. Réglables ; contrôlées au
 * démarrage : une valeur absente, nulle ou négative, ou des durées qui ne vérifient pas
 * {@code alert-after < retry-for < delete-after}, empêchent le cœur de démarrer, avec un message qui nomme la
 * propriété.
 *
 * @param alertAfter âge, depuis sa publication, au-delà duquel une livraison incomplète produit une alerte
 *     d'exploitation (une seule fois par livraison) ; 5 minutes
 * @param retryFor âge au-delà duquel une livraison incomplète n'est plus reprise, ni par la reprise périodique ni au
 *     démarrage ; 1 heure
 * @param deleteAfter âge au-delà duquel une livraison incomplète est supprimée du registre ; 30 jours
 */
@ConfigurationProperties("fidju.events")
record EventPublicationRetentionProperties(
        @DefaultValue("5m") Duration alertAfter,
        @DefaultValue("1h") Duration retryFor,
        @DefaultValue("30d") Duration deleteAfter) {

    static final String PREFIX = "fidju.events.";

    EventPublicationRetentionProperties {
        requirePositive(alertAfter, "alert-after");
        requirePositive(retryFor, "retry-for");
        requirePositive(deleteAfter, "delete-after");
        if (alertAfter.compareTo(retryFor) >= 0) {
            throw new IllegalArgumentException(PREFIX + "alert-after (" + alertAfter + ") doit être plus court que "
                    + PREFIX + "retry-for (" + retryFor + ").");
        }
        if (retryFor.compareTo(deleteAfter) >= 0) {
            throw new IllegalArgumentException(PREFIX + "retry-for (" + retryFor + ") doit être plus court que "
                    + PREFIX + "delete-after (" + deleteAfter + ").");
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(
                    PREFIX + name + " doit être une durée strictement positive, reçu : " + value);
        }
    }
}
