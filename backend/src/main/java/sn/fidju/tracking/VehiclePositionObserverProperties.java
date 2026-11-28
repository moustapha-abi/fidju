package sn.fidju.tracking;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Réglages techniques de l'exécuteur des {@link VehiclePositionObserver} (préfixe
 * {@code fidju.tracking.position-observers}). Aucune valeur métier : ce sont des bornes de ressources.
 *
 * @param threads nombre de fils qui appellent les observateurs, au moins 1 (2 par défaut) ; un fil ne traite qu'un
 *     véhicule à la fois
 * @param queueCapacity nombre de véhicules qui peuvent attendre un fil, au moins 1 (64 par défaut) ; au-delà, la
 *     position du véhicule qui n'avait encore aucune tâche est abandonnée (journalisée sans coordonnée)
 */
@ConfigurationProperties("fidju.tracking.position-observers")
record VehiclePositionObserverProperties(
        @DefaultValue("2") int threads, @DefaultValue("64") int queueCapacity) {

    VehiclePositionObserverProperties {
        if (threads < 1) {
            throw new IllegalArgumentException(
                    "fidju.tracking.position-observers.threads doit être au moins égal à 1, reçu : " + threads);
        }
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("fidju.tracking.position-observers.queue-capacity doit être au moins"
                    + " égal à 1, reçu : " + queueCapacity);
        }
    }
}
