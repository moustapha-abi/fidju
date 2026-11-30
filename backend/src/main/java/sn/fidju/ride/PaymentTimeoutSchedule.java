package sn.fidju.ride;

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
 * Tâche planifiée du message {@code PAYMENT_TIMEOUT} (L1-PAY-02, partie 5) : à chaque pause
 * ({@link PaymentTimeoutScheduleProperties}), les courses dont l'échéance du paiement mobile est atteinte reçoivent
 * leur message, une fois ({@link PaymentTimeoutEmission}). Modèle : {@code dispatch.OfferExpiry}.
 *
 * <p>Chaque course est traitée dans sa propre transaction : l'échec de l'une n'annule pas les autres déjà traitées, et
 * la course en échec est reprise à la passe suivante (sans marqueur, sans message). L'échec est journalisé par sa
 * classe seulement. Plusieurs instances du cœur peuvent tourner : le verrouillage de la ligne ({@code FOR UPDATE SKIP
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
        try {
            while (Boolean.TRUE.equals(transaction.execute(status -> emission.emitNext()))) {
                handled++;
            }
        } catch (RuntimeException e) {
            log.warn("Émission des PAYMENT_TIMEOUT interrompue après {} course(s) : {}.", handled,
                    e.getClass().getSimpleName());
        }
        return handled;
    }
}
