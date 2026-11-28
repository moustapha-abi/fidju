package sn.fidju.shared;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Reprise périodique des livraisons d'événements en échec (préfixe {@code fidju.events.resubmission}), voir
 * {@link EventPublicationResubmission}. Valeurs techniques, pas des règles métier ; la durée des réessais est
 * {@code fidju.events.retry-for} ({@link EventPublicationRetentionProperties}). Contrôlées au démarrage : une valeur
 * hors bornes empêche le cœur de démarrer, avec un message qui nomme la propriété ; {@code older-than} doit aussi être
 * plus court que {@code fidju.events.retry-for} (contrôle fait par {@link EventPublicationResubmission}).
 *
 * @param interval délai entre deux reprises, compté de la fin de l'une au début de la suivante, et avant la première ;
 *     strictement positif ; 1 minute
 * @param olderThan âge minimal, depuis sa publication, d'une livraison incomplète pour être rejouée ; laisse à une
 *     livraison normale le temps d'aboutir ; positif ou nul ; 1 minute
 */
@ConfigurationProperties("fidju.events.resubmission")
record EventPublicationResubmissionProperties(
        @DefaultValue("1m") Duration interval, @DefaultValue("1m") Duration olderThan) {

    static final String PREFIX = "fidju.events.resubmission.";

    EventPublicationResubmissionProperties {
        if (interval == null || interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException(
                    PREFIX + "interval doit être une durée strictement positive, reçu : " + interval);
        }
        if (olderThan == null || olderThan.isNegative()) {
            throw new IllegalArgumentException(
                    PREFIX + "older-than doit être une durée positive ou nulle, reçu : " + olderThan);
        }
    }
}
