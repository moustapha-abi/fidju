package sn.fidju.driver;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Déclare la règle de la note du chauffeur ({@link DriverRatingProperties}, ADR 0033). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DriverRatingProperties.class)
class DriverRatingConfiguration {}
