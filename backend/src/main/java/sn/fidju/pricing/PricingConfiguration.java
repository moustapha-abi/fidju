package sn.fidju.pricing;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Paramètres du module ({@link PricingProperties}). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({PricingProperties.class, PromoCodeProperties.class})
class PricingConfiguration {}
