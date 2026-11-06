package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** Paramètres du module ({@code fidju.tracking}), liés comme au démarrage du cœur ; sans base. */
class TrackingPropertiesTests {

    @Test
    void theMaxBatchSizeHasNoDefaultValue() {
        TrackingProperties properties = bind(Map.of());

        assertThat(properties.hasMaxBatchSize()).isFalse();
        assertThatThrownBy(properties::requiredMaxBatchSize)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fidju.tracking.max-batch-size");
    }

    @Test
    void anEmptyValueMeansNotConfigured() {
        // application.yml : max-batch-size: ${FIDJU_TRACKING_MAX_BATCH_SIZE:} (vide sans la variable).
        assertThat(bind(Map.of("fidju.tracking.max-batch-size", "")).hasMaxBatchSize()).isFalse();
    }

    @Test
    void aConfiguredSizeIsRead() {
        assertThat(bind(Map.of("fidju.tracking.max-batch-size", "1")).requiredMaxBatchSize()).isEqualTo(1);
        assertThat(bind(Map.of("fidju.tracking.max-batch-size", "250")).requiredMaxBatchSize()).isEqualTo(250);
    }

    @Test
    void aSizeBelowOnePreventsTheStart() {
        assertThatThrownBy(() -> bind(Map.of("fidju.tracking.max-batch-size", "0")))
                .isInstanceOf(BindException.class)
                .rootCause()
                .hasMessageContaining("fidju.tracking.max-batch-size");
        assertThatThrownBy(() -> new TrackingProperties(-1, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aNonIntegerSizePreventsTheStart() {
        assertThatThrownBy(() -> bind(Map.of("fidju.tracking.max-batch-size", "2.5")))
                .isInstanceOf(BindException.class);
    }

    @Test
    void theSilentTabletThresholdHasNoDefaultValue() {
        assertThat(bind(Map.of()).silentTabletThreshold()).isEmpty();
        // application.yml : silent-tablet-threshold-seconds: ${FIDJU_TRACKING_SILENT_TABLET_THRESHOLD_SECONDS:}.
        assertThat(bind(Map.of("fidju.tracking.silent-tablet-threshold-seconds", "")).silentTabletThreshold())
                .isEmpty();
    }

    @Test
    void aConfiguredSilentTabletThresholdIsRead() {
        assertThat(bind(Map.of("fidju.tracking.silent-tablet-threshold-seconds", "1")).silentTabletThreshold())
                .contains(Duration.ofSeconds(1));
        assertThat(bind(Map.of("fidju.tracking.silent-tablet-threshold-seconds", "300")).silentTabletThreshold())
                .contains(Duration.ofSeconds(300));
    }

    @Test
    void aSilentTabletThresholdBelowOnePreventsTheStart() {
        assertThatThrownBy(() -> bind(Map.of("fidju.tracking.silent-tablet-threshold-seconds", "0")))
                .isInstanceOf(BindException.class)
                .rootCause()
                .hasMessageContaining("fidju.tracking.silent-tablet-threshold-seconds");
        assertThatThrownBy(() -> new TrackingProperties(null, -5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bind(Map.of("fidju.tracking.silent-tablet-threshold-seconds", "1.5")))
                .isInstanceOf(BindException.class);
    }

    private static TrackingProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("fidju.tracking", TrackingProperties.class);
    }
}
