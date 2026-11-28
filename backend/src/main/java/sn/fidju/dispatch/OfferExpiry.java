package sn.fidju.dispatch;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Expiration des propositions de course (L1-DSP-01, partie 4a) : à chaque pause ({@link OfferExpiryProperties}), les
 * propositions en attente dont l'échéance est atteinte sont closes ({@code EXPIRED}) et la course est proposée au
 * candidat suivant, ou basculée chez l'opérateur ({@link DispatchAttribution#expireNext}).
 *
 * <p>Chaque proposition échue est traitée dans sa propre transaction : l'échec de l'une n'annule pas les autres déjà
 * traitées, et la proposition en échec reste en attente, reprise à la pause suivante. L'échec est journalisé par sa
 * classe seulement. Plusieurs instances du cœur peuvent tourner : le verrou du module ({@link DispatchOffers#lockProposals})
 * et le verrouillage de la ligne ({@code FOR UPDATE SKIP LOCKED}) font passer les expirations l'une après l'autre sans
 * jamais clore deux fois la même proposition.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(OfferExpiryProperties.class)
class OfferExpiry implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(OfferExpiry.class);

    private final DispatchAttribution attribution;
    private final TransactionTemplate transaction;
    private final Duration interval;

    OfferExpiry(
            DispatchAttribution attribution, PlatformTransactionManager transactionManager, OfferExpiryProperties properties) {
        this.attribution = attribution;
        this.transaction = new TransactionTemplate(transactionManager);
        this.interval = properties.interval();
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new FixedDelayTask(this::expireDue, interval, interval));
    }

    /**
     * Traite toutes les propositions échues à cet instant.
     *
     * @return nombre de propositions traitées
     */
    int expireDue() {
        int handled = 0;
        try {
            while (Boolean.TRUE.equals(transaction.execute(status -> attribution.expireNext()))) {
                handled++;
            }
        } catch (RuntimeException e) {
            log.warn("Expiration des propositions interrompue après {} traitée(s) : {}.", handled,
                    e.getClass().getSimpleName());
        }
        return handled;
    }
}
