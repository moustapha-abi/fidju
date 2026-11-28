package sn.fidju.tracking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Paramètres du module ({@link TrackingProperties}) ; avertissement au démarrage si la taille de lot ou le délai de la
 * tablette silencieuse manque.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({TrackingProperties.class, VehiclePositionObserverProperties.class})
class TrackingConfiguration {

    private static final Logger log = LoggerFactory.getLogger(TrackingConfiguration.class);

    TrackingConfiguration(TrackingProperties properties) {
        if (!properties.hasMaxBatchSize()) {
            log.warn("{} n'est pas configurée (FIDJU_TRACKING_MAX_BATCH_SIZE) : tout envoi de positions échouera.",
                    TrackingProperties.MAX_BATCH_SIZE);
        }
        if (properties.silentTabletThreshold().isEmpty()) {
            log.warn("{} n'est pas configuré (FIDJU_TRACKING_SILENT_TABLET_THRESHOLD_SECONDS) : aucune alerte"
                            + " « tablette silencieuse » ne sera créée.",
                    TrackingProperties.SILENT_TABLET_THRESHOLD);
        }
    }
}
