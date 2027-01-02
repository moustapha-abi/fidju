package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Partage du trajet : fermé tant que l'adresse et les plafonds manquent ; valeurs invalides refusées au démarrage. */
class RideShareLinkPropertiesTests {

    private static final Duration TWO_HOURS = Duration.ofHours(2);
    private static final Duration AFTER_END = Duration.ofMinutes(15);

    @Test
    void withoutAddressNorLimitsSharingIsClosed() {
        RideShareLinkProperties properties = new RideShareLinkProperties(TWO_HOURS, " ", null, null, null, AFTER_END);

        assertThat(properties.missing()).hasSize(4);
    }

    @Test
    void theTokenReplacesThePlaceholder() {
        RideShareLinkProperties properties = new RideShareLinkProperties(
                TWO_HOURS, "https://suivi.example.test/{token}", 1, 1, Duration.ofHours(1), AFTER_END);

        assertThat(properties.missing()).isEmpty();
        assertThat(properties.url("abc")).isEqualTo("https://suivi.example.test/abc");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "http://suivi.example.test/{token}",
        "https://suivi.example.test/",
        "https://suivi.example.test/{token}/{token}"
    })
    void anInvalidAddressStopsTheStartup(String template) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RideShareLinkProperties(TWO_HOURS, template, null, null, null, AFTER_END));
    }

    @Test
    void aMissingZeroOrNegativeErasureIntervalStopsTheStartup() {
        for (Duration interval : new Duration[] {null, Duration.ZERO, Duration.ofMinutes(-1)}) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new RideShareLinkErasureScheduleProperties(interval))
                    .withMessageContaining("response-erasure-interval");
        }
    }

    @Test
    void zeroLimitsAndDurationsStopTheStartup() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RideShareLinkProperties(Duration.ZERO, null, null, null, null, AFTER_END));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RideShareLinkProperties(TWO_HOURS, null, 0, null, null, AFTER_END));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RideShareLinkProperties(TWO_HOURS, null, null, 0, null, AFTER_END));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RideShareLinkProperties(TWO_HOURS, null, null, null, Duration.ZERO, AFTER_END));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RideShareLinkProperties(TWO_HOURS, null, null, null, null, Duration.ZERO))
                .withMessageContaining("after-ride-end");
    }
}
