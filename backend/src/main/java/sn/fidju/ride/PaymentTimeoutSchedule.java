package sn.fidju.ride;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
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
 * Tâche planifiée du message {@code PAYMENT_TIMEOUT} (L1-PAY-02, partie 5) : à chaque pause
 * ({@link PaymentTimeoutScheduleProperties}), les courses dont l'échéance du paiement mobile est atteinte reçoivent
 * leur message, une fois ({@link PaymentTimeoutEmission}). Modèle : {@code dispatch.OfferExpiry}.
 *
 * <p>Chaque course est traitée dans sa propre transaction : l'échec de l'une n'annule pas les autres déjà traitées, et
 * la course en échec est écartée pour le reste de la passe, pour ne pas bloquer les suivantes, et reprise à la passe
 * suivante (sans marqueur, sans message). Le journal ne porte que son identifiant et la classe de l'erreur. Plusieurs instances du cœur peuvent tourner : le verrouillage de la ligne ({@code FOR UPDATE SKIP
 * LOCKED}) et la clé primaire du marqueur ({@code ride_payment_timeouts}) empêchent toute double émission. Après un
 * redémarrage, la première passe émet pour les échéances atteintes pendant l'arrêt et pas encore marquées.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(PaymentTimeoutScheduleProperties.class)
class PaymentTimeoutSchedule implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(PaymentTimeoutSchedule.class);

    private final PaymentTimeoutEmission emission;
    private final TransactionTemplate transaction;
    private final Duration interval;

    PaymentTimeoutSchedule(
            PaymentTimeoutEmission emission,
            PlatformTransactionManager transactionManager,
            PaymentTimeoutScheduleProperties properties) {
        this.emission = emission;
        this.transaction = new TransactionTemplate(transactionManager);
        this.interval = properties.interval();
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new FixedDelayTask(this::emitDue, interval, interval));
    }

    /**
     * Traite toutes les échéances atteintes à cet instant.
     *
     * @return nombre de courses traitées
     */
    int emitDue() {
        int handled = 0;
        // Courses dont le traitement a échoué dans cette passe : écartées pour la suite de la passe, reprises à la suivante.
        Set<UUID> failed = new HashSet<>();
        while (true) {
            try {
                if (!Boolean.TRUE.equals(transaction.execute(status -> emission.emitNext(failed)))) {
                    break;
                }
                handled++;
            } catch (PaymentTimeoutEmission.EmissionFailed e) {
                // Identifiant de course seulement, jamais d'autre donnée ; la cause n'est journalisée que par sa classe.
                log.warn("PAYMENT_TIMEOUT de la course {} non émis, course écartée pour cette passe : {}.", e.rideId(),
                        e.getCause().getClass().getSimpleName());
                failed.add(e.rideId());
            } catch (RuntimeException e) {
                log.warn("Émission des PAYMENT_TIMEOUT interrompue après {} course(s) : {}.", handled,
                        e.getClass().getSimpleName());
                break;
            }
        }
        return handled;
    }
}
