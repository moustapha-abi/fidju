package sn.fidju.shared;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Reprise périodique des livraisons d'événements restées incomplètes dans le registre de publications de Spring
 * Modulith ({@code docs/conception/evenements-modules.md}, section 1, règles 5 et 11 ; table
 * {@code fidju.event_publication}, migration V16).
 *
 * <p>Un écouteur {@code @ApplicationModuleListener} qui échoue laisse sa livraison au registre. Spring Modulith la
 * rejoue au redémarrage ({@code spring.modulith.events.republish-outstanding-events-on-restart}) ; ce composant la
 * rejoue aussi en cours de fonctionnement, sans attendre un redémarrage : toutes les {@code interval}, chaque livraison
 * incomplète publiée depuis plus de {@code older-than} est soumise de nouveau à son écouteur, de façon asynchrone
 * ({@link EventPublicationResubmissionProperties}). Une livraison qui échoue encore reste au registre pour la reprise
 * suivante.
 *
 * <p>Une livraison encore en cours (écouteur lent) peut être rejouée en même temps : les écouteurs sont idempotents
 * (règle 7), la seconde exécution ne fait rien de plus. Aucun technicien n'est prévenu ici : la supervision des
 * livraisons en échec (règle 11) reste à brancher ; le journal donne seulement leur nombre, sans leur contenu.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(EventPublicationResubmissionProperties.class)
class EventPublicationResubmission implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(EventPublicationResubmission.class);

    private final IncompleteEventPublications publications;
    private final EventPublicationResubmissionProperties properties;
    private final Clock clock;

    EventPublicationResubmission(
            IncompleteEventPublications publications, EventPublicationResubmissionProperties properties, Clock clock) {
        this.publications = publications;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new FixedDelayTask(this::resubmit, properties.interval(), properties.interval()));
    }

    /**
     * Soumet de nouveau à leur écouteur les livraisons incomplètes publiées avant {@code maintenant - older-than}.
     *
     * @return nombre de livraisons soumises de nouveau
     */
    int resubmit() {
        Instant publishedBefore = clock.instant().minus(properties.olderThan());
        AtomicInteger resubmitted = new AtomicInteger();
        publications.resubmitIncompletePublications(publication -> {
            if (publication.getPublicationDate().isBefore(publishedBefore)) {
                resubmitted.incrementAndGet();
                return true;
            }
            return false;
        });
        int count = resubmitted.get();
        if (count > 0) {
            log.warn(
                    "{} livraison(s) d'événement incomplète(s) depuis plus de {} :"
                            + " soumise(s) de nouveau à leur écouteur.",
                    count,
                    properties.olderThan());
        }
        return count;
    }
}
