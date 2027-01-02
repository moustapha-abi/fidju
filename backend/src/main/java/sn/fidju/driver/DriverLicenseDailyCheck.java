package sn.fidju.driver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Vérification quotidienne des permis (L1-DRV-03) : un permis entre dans son préavis, ou expire, au changement de jour
 * du fuseau métier, sans aucune écriture. Passe à 00:05 dans ce fuseau (réglage technique, pas une valeur métier) et au
 * démarrage du cœur, pour rattraper un changement de jour manqué. Une passe répétée ne crée pas de doublon : le
 * consommateur est idempotent. Désactivable par {@code fidju.driver.license-expiry-check.enabled}, fixé à
 * {@code false} pour les tests.
 */
@Component
@EnableScheduling
class DriverLicenseDailyCheck {

    static final String CRON = "0 5 0 * * *";

    static final String ENABLED = "${fidju.driver.license-expiry-check.enabled:true}";

    private static final Logger log = LoggerFactory.getLogger(DriverLicenseDailyCheck.class);

    private final DriverLicenses licenses;
    private final boolean enabled;

    DriverLicenseDailyCheck(DriverLicenses licenses, @Value(ENABLED) boolean enabled) {
        this.licenses = licenses;
        this.enabled = enabled;
    }

    @Scheduled(cron = CRON, zone = "${fidju.business-zone}")
    public void checkOnSchedule() {
        if (enabled) {
            int count = licenses.publishDue();
            log.info("Vérification des permis : {} permis à signaler.", count);
        }
    }

    /** Un échec au démarrage est journalisé sans empêcher le démarrage : la passe de 00:05 reprend tous les permis. */
    @EventListener(ApplicationReadyEvent.class)
    public void checkOnStartup() {
        try {
            checkOnSchedule();
        } catch (RuntimeException e) {
            log.error("Démarrage : vérification des permis en échec ; reprise à la prochaine passe quotidienne.", e);
        }
    }
}
