package sn.fidju.tracking;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Réglages techniques du module ({@link VehiclePositionObserverProperties}). La taille maximale d'un lot et le délai de
 * la tablette silencieuse ne sont plus des propriétés : ils viennent des paramètres de suivi saisis par un
 * administrateur ({@link TrackingSettingsStore}), sans valeur de repli.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(VehiclePositionObserverProperties.class)
class TrackingConfiguration {}
