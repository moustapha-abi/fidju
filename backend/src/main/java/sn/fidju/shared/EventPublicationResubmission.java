package sn.fidju.shared;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Sort des livraisons d'événements restées incomplètes dans le registre de publications de Spring Modulith
 * ({@code docs/conception/evenements-modules.md}, section 1, règles 5 et 11 ; table {@code fidju.event_publication},
 * migration V16), selon la décision du product owner du 1er novembre 2026 (option A).
 *
 * <p>Un écouteur {@code @ApplicationModuleListener} qui échoue, ou que l'arrêt du processus interrompt, laisse sa
 * livraison au registre. Ce composant :
 *
 * <ul>
 *   <li><strong>la reprend pendant une heure</strong> ({@code fidju.events.retry-for}) : toutes les
 *       {@code fidju.events.resubmission.interval}, chaque livraison incomplète publiée depuis plus de
 *       {@code fidju.events.resubmission.older-than} et depuis moins de {@code retry-for} est soumise de nouveau à son
 *       écouteur, de façon asynchrone ; au démarrage du cœur ({@link ApplicationReadyEvent}), chaque livraison
 *       incomplète publiée depuis moins de {@code retry-for}. Au-delà, plus aucune reprise automatique. La reprise au
 *       démarrage de Spring Modulith ({@code spring.modulith.events.republish-outstanding-events-on-restart}) est
 *       désactivée : elle rejouerait aussi les livraisons de plus d'une heure ;
 *   <li><strong>produit une alerte d'exploitation à cinq minutes</strong> ({@code fidju.events.alert-after}) : journal
 *       de niveau {@code ERROR} au marqueur {@value #ALERT_MARKER}, une seule fois par livraison et par démarrage du
 *       cœur, avec l'identifiant de la livraison, le type de l'événement, l'écouteur et l'heure de publication, jamais
 *       le contenu de l'événement. La supervision d'exploitation (règle 11) se branchera sur ce marqueur ;
 *   <li><strong>la supprime du registre à trente jours</strong> ({@code fidju.events.delete-after}) : une fois par
 *       heure ; le journal donne seulement le nombre de livraisons supprimées.
 * </ul>
 *
 * <p>Une livraison encore en cours (écouteur lent) peut être reprise en même temps : les écouteurs sont idempotents
 * (règle 7), la seconde exécution ne fait rien de plus. Les âges sont comptés sur l'horloge du cœur ({@link Clock}).
 * Paramètres : {@link EventPublicationResubmissionProperties} et {@link EventPublicationRetentionProperties}.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties({
    EventPublicationResubmissionProperties.class,
    EventPublicationRetentionProperties.class
})
class EventPublicationResubmission implements SchedulingConfigurer {

    /** Marqueur stable de l'alerte d'une livraison en échec, pour la supervision d'exploitation. Ne pas changer. */
    static final String ALERT_MARKER = "EVENT_PUBLICATION_FAILED";

    /** Intervalle de la suppression des livraisons trop anciennes. */
    static final Duration PURGE_INTERVAL = Duration.ofHours(1);

    private static final Logger log = LoggerFactory.getLogger(EventPublicationResubmission.class);

    private final IncompleteEventPublications publications;
    private final IncompleteDeliveries deliveries;
    private final EventPublicationResubmissionProperties resubmission;
    private final EventPublicationRetentionProperties retention;
    private final Clock clock;

    /** Livraisons déjà signalées depuis le démarrage : une seule alerte par livraison. */
    private final Set<UUID> alerted = ConcurrentHashMap.newKeySet();

    EventPublicationResubmission(
            IncompleteEventPublications publications,
            IncompleteDeliveries deliveries,
            EventPublicationResubmissionProperties resubmission,
            EventPublicationRetentionProperties retention,
            Clock clock) {
        if (resubmission.olderThan().compareTo(retention.retryFor()) >= 0) {
            throw new IllegalArgumentException(EventPublicationResubmissionProperties.PREFIX + "older-than ("
                    + resubmission.olderThan() + ") doit être plus court que "
                    + EventPublicationRetentionProperties.PREFIX + "retry-for (" + retention.retryFor() + ").");
        }
        this.publications = publications;
        this.deliveries = deliveries;
        this.resubmission = resubmission;
        this.retention = retention;
        this.clock = clock;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        Duration interval = resubmission.interval();
        registrar.addFixedDelayTask(new FixedDelayTask(this::resubmit, interval, interval));
        registrar.addFixedDelayTask(new FixedDelayTask(this::alertOnFailedDeliveries, interval, interval));
        registrar.addFixedDelayTask(new FixedDelayTask(this::deleteExpiredDeliveries, PURGE_INTERVAL, interval));
    }

    /** Reprise au démarrage du cœur, à la place de celle de Spring Modulith (désactivée). */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        resubmitOnStartup();
    }

    /**
     * Soumet de nouveau à leur écouteur les livraisons incomplètes publiées depuis plus de {@code older-than} et depuis
     * moins de {@code retry-for}.
     *
     * @return nombre de livraisons soumises de nouveau
     */
    int resubmit() {
        Instant now = clock.instant();
        Instant publishedBefore = now.minus(resubmission.olderThan());
        Instant notBefore = now.minus(retention.retryFor());
        int count = resubmitWhere(publication -> publication.getPublicationDate().isBefore(publishedBefore)
                && publication.getPublicationDate().isAfter(notBefore));
        if (count > 0) {
            log.warn(
                    "{} livraison(s) d'événement incomplète(s) depuis plus de {} : soumise(s) de nouveau à leur"
                            + " écouteur.",
                    count,
                    resubmission.olderThan());
        }
        return count;
    }

    /**
     * Au démarrage : soumet de nouveau à leur écouteur les livraisons incomplètes publiées depuis moins de
     * {@code retry-for}, quel que soit {@code older-than} (aucune n'est en cours dans ce processus qui démarre).
     *
     * @return nombre de livraisons soumises de nouveau
     */
    int resubmitOnStartup() {
        Instant notBefore = clock.instant().minus(retention.retryFor());
        int count = resubmitWhere(publication -> publication.getPublicationDate().isAfter(notBefore));
        log.info(
                "Démarrage : {} livraison(s) d'événement incomplète(s) de moins de {} soumise(s) de nouveau à leur"
                        + " écouteur.",
                count,
                retention.retryFor());
        return count;
    }

    private int resubmitWhere(Predicate<EventPublication> filter) {
        AtomicInteger resubmitted = new AtomicInteger();
        publications.resubmitIncompletePublications(publication -> {
            if (filter.test(publication)) {
                resubmitted.incrementAndGet();
                return true;
            }
            return false;
        });
        return resubmitted.get();
    }

    /**
     * Alerte d'exploitation pour chaque livraison incomplète publiée depuis plus de {@code alert-after} et pas encore
     * signalée depuis le démarrage : journal {@code ERROR} au marqueur {@value #ALERT_MARKER}, sans le contenu de
     * l'événement. Les livraisons signalées qui ont quitté le registre (terminées ou supprimées) sont oubliées.
     *
     * @return nombre d'alertes émises
     */
    int alertOnFailedDeliveries() {
        List<IncompleteDeliveries.IncompleteDelivery> failed =
                deliveries.publishedBefore(clock.instant().minus(retention.alertAfter()));
        Set<UUID> stillFailed =
                failed.stream().map(IncompleteDeliveries.IncompleteDelivery::id).collect(Collectors.toSet());
        alerted.retainAll(stillFailed);
        int count = 0;
        for (IncompleteDeliveries.IncompleteDelivery delivery : failed) {
            if (alerted.add(delivery.id())) {
                count++;
                log.error(
                        "{} livraison {} incomplète depuis plus de {} : événement {}, écouteur {}, publiée à {}.",
                        ALERT_MARKER,
                        delivery.id(),
                        retention.alertAfter(),
                        delivery.eventType(),
                        delivery.listenerId(),
                        delivery.publishedAt());
            }
        }
        return count;
    }

    /**
     * Supprime du registre les livraisons incomplètes publiées depuis plus de {@code delete-after}. Le journal donne
     * seulement leur nombre.
     *
     * @return nombre de livraisons supprimées
     */
    int deleteExpiredDeliveries() {
        int deleted = deliveries.deletePublishedBefore(clock.instant().minus(retention.deleteAfter()));
        if (deleted > 0) {
            log.warn(
                    "{} livraison(s) d'événement incomplète(s) depuis plus de {} supprimée(s) du registre de"
                            + " publications.",
                    deleted,
                    retention.deleteAfter());
        }
        return deleted;
    }
}
