package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** Paramètres du module ({@code fidju.pricing}), liés comme au démarrage du cœur ; sans base. */
class PricingPropertiesTests {

    @Test
    void theEstimateValidityHasNoDefaultValue() {
        PricingProperties properties = bind(Map.of());

        assertThat(properties.hasEstimateValidity()).isFalse();
        assertThatThrownBy(properties::requiredEstimateValidity)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.pricing.estimate-validity");
    }

    @Test
    void anEmptyValueMeansNotConfigured() {
        // application.yml : estimate-validity: ${FIDJU_PRICING_ESTIMATE_VALIDITY:} (vide sans la variable).
        assertThat(bind(Map.of("fidju.pricing.estimate-validity", "")).hasEstimateValidity()).isFalse();
    }

    @Test
    void aConfiguredValidityIsRead() {
        PricingProperties properties = bind(Map.of("fidju.pricing.estimate-validity", "10m"));

        assertThat(properties.requiredEstimateValidity()).isEqualTo(Duration.ofMinutes(10));
        assertThat(bind(Map.of("fidju.pricing.estimate-validity", "PT90S")).requiredEstimateValidity())
                .isEqualTo(Duration.ofSeconds(90));
    }

    @Test
    void aZeroOrNegativeValidityPreventsTheStart() {
        assertThatThrownBy(() -> bind(Map.of("fidju.pricing.estimate-validity", "0s")))
                .isInstanceOf(BindException.class)
                .rootCause()
                .hasMessageContaining("fidju.pricing.estimate-validity");
        assertThatThrownBy(() -> new PricingProperties(Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static PricingProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("fidju.pricing", PricingProperties.class);
    }
}
