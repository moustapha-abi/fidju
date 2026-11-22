package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Paramètres de la limite de débit des appels sans compte : aucune valeur par défaut, une opération sans ses quatre
 * valeurs reste fermée, et le cœur démarre avec un avertissement (ADR 0063, décision 7 ; question 51).
 */
@ExtendWith(OutputCaptureExtension.class)
class AnonymousAccessPropertiesTests {

    private static final String ESTIMATE = "fidju.anonymous-access.price-estimate.";
    private static final String LANDMARKS = "fidju.anonymous-access.landmarks.";

    private static AnonymousAccessProperties bind(Map<String, String> source) {
        return new Binder(new MapConfigurationPropertySource(source))
                .bind("fidju.anonymous-access", AnonymousAccessProperties.class)
                .orElseGet(() -> new AnonymousAccessProperties(null, null));
    }

    @Test
    void withoutAnyValueBothOperationsStayClosedAndNothingIsInvented() {
        AnonymousAccessProperties properties = bind(Map.of());
        for (AnonymousOperation operation : AnonymousOperation.values()) {
            assertThat(properties.of(operation).isComplete()).as(operation.name()).isFalse();
            assertThat(properties.of(operation).perIpLimit()).isNull();
            assertThat(properties.of(operation).globalWindow()).isNull();
        }
    }

    @Test
    void emptyValuesFromUnsetEnvironmentVariablesAreSeenAsMissing() {
        AnonymousAccessProperties properties = bind(Map.of(
                ESTIMATE + "per-ip-limit", "",
                ESTIMATE + "per-ip-window", "",
                ESTIMATE + "global-limit", "",
                ESTIMATE + "global-window", ""));
        assertThat(properties.priceEstimate().isComplete()).isFalse();
        assertThat(properties.priceEstimate().missing())
                .containsExactly("per-ip-limit", "per-ip-window", "global-limit", "global-window");
    }

    @Test
    void anOperationIsCompleteOnlyWithItsFourValuesAndEachOperationIsIndependent() {
        AnonymousAccessProperties properties = bind(Map.of(
                ESTIMATE + "per-ip-limit", "20",
                ESTIMATE + "per-ip-window", "1m",
                ESTIMATE + "global-limit", "500",
                ESTIMATE + "global-window", "3600s",
                LANDMARKS + "per-ip-limit", "20"));
        assertThat(properties.priceEstimate().isComplete()).isTrue();
        assertThat(properties.priceEstimate().perIpWindow()).isEqualTo(Duration.ofMinutes(1));
        assertThat(properties.priceEstimate().globalWindow()).isEqualTo(Duration.ofHours(1));
        assertThat(properties.landmarks().isComplete()).isFalse();
        assertThat(properties.landmarks().missing()).containsExactly("per-ip-window", "global-limit", "global-window");
    }

    @Test
    void aNullOrNegativeValueStopsTheStartup() {
        assertThatThrownBy(() -> bind(Map.of(ESTIMATE + "per-ip-limit", "0"))).isInstanceOf(BindException.class);
        assertThatThrownBy(() -> bind(Map.of(LANDMARKS + "global-limit", "-5"))).isInstanceOf(BindException.class);
        assertThatThrownBy(() -> bind(Map.of(ESTIMATE + "global-window", "0s"))).isInstanceOf(BindException.class);
        assertThatThrownBy(() -> bind(Map.of(LANDMARKS + "per-ip-window", "-1m"))).isInstanceOf(BindException.class);
    }

    @Test
    void anIncompleteOperationIsClosedAndTheStartupWarnsWithTheMissingPropertyNames(CapturedOutput output) {
        AnonymousAccessProperties properties = bind(Map.of(
                ESTIMATE + "per-ip-limit", "20",
                ESTIMATE + "per-ip-window", "1m",
                ESTIMATE + "global-limit", "500",
                ESTIMATE + "global-window", "1m",
                LANDMARKS + "per-ip-limit", "20"));
        AnonymousAccess access = new AnonymousAccess(properties, Clock.systemUTC());

        assertThat(access.isOpen(AnonymousOperation.PRICE_ESTIMATE)).isTrue();
        assertThat(access.isOpen(AnonymousOperation.LANDMARKS)).isFalse();
        assertThat(output.getAll())
                .contains("listLandmarks fermé", "per-ip-window", "global-limit", "global-window")
                .doesNotContain("createPriceEstimate fermé");
        assertThatThrownBy(() -> access.admit(AnonymousOperation.LANDMARKS, "203.0.113.7"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anOpenOperationCountsItsCalls() {
        AnonymousAccessProperties properties = bind(Map.of(
                LANDMARKS + "per-ip-limit", "1",
                LANDMARKS + "per-ip-window", "1m",
                LANDMARKS + "global-limit", "10",
                LANDMARKS + "global-window", "1m"));
        AnonymousAccess access = new AnonymousAccess(properties, Clock.systemUTC());
        assertThat(access.admit(AnonymousOperation.LANDMARKS, "203.0.113.7").allowed()).isTrue();
        assertThat(access.admit(AnonymousOperation.LANDMARKS, "203.0.113.7").allowed()).isFalse();
    }
}
