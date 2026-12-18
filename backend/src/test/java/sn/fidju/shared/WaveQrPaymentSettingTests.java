package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.config.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Réglage « paiement Wave par QR fixe actif » (ADR 0089) : inactif par défaut, actif seulement sur {@code true}, jamais
 * activé par une valeur vide ; une valeur invalide empêche le démarrage.
 */
class WaveQrPaymentSettingTests {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(WaveQrPaymentSetting.class);

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE", " true "})
    void trueActivatesTheSetting(String value) {
        assertThat(new WaveQrPaymentSetting(value).isEnabled()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", "", "   "})
    void falseAndEmptyValuesLeaveTheSettingInactive(String value) {
        assertThat(new WaveQrPaymentSetting(value).isEnabled()).isFalse();
    }

    @Test
    void aNullValueLeavesTheSettingInactive() {
        assertThat(new WaveQrPaymentSetting(null).isEnabled()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes", "oui", "1", "0", "on", "truee", "activé"})
    void anyOtherValueStopsTheStartupAndNamesTheVariable(String value) {
        assertThatThrownBy(() -> new WaveQrPaymentSetting(value))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FIDJU_PAYMENT_WAVE_QR_ENABLED");
    }

    @Test
    void theSettingIsInactiveWhenTheVariableIsAbsent() {
        runner.run(context -> assertThat(context.getBean(WaveQrPaymentSetting.class).isEnabled()).isFalse());
    }

    @Test
    void theSettingIsInactiveWhenThePropertyIsEmpty() {
        runner.withPropertyValues("fidju.payment.wave-qr.enabled=")
                .run(context -> assertThat(context.getBean(WaveQrPaymentSetting.class).isEnabled()).isFalse());
    }

    @Test
    void theSettingIsActiveWhenThePropertyIsTrue() {
        runner.withPropertyValues("fidju.payment.wave-qr.enabled=true")
                .run(context -> assertThat(context.getBean(WaveQrPaymentSetting.class).isEnabled()).isTrue());
    }

    @Test
    void anInvalidPropertyStopsTheContext() {
        runner.withPropertyValues("fidju.payment.wave-qr.enabled=peut-etre")
                .run(context -> assertThat(context).hasFailed());
    }

    // application.yml : la variable FIDJU_PAYMENT_WAVE_QR_ENABLED alimente la propriété, `false` si elle est absente.

    @Test
    void applicationYmlLeavesTheSettingInactiveWithoutTheVariable() {
        runner.withInitializer(new ConfigDataApplicationContextInitializer())
                .run(context -> assertThat(context.getBean(WaveQrPaymentSetting.class).isEnabled()).isFalse());
    }

    @Test
    void applicationYmlLeavesTheSettingInactiveWithAnEmptyVariable() {
        runner.withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("FIDJU_PAYMENT_WAVE_QR_ENABLED=")
                .run(context -> assertThat(context.getBean(WaveQrPaymentSetting.class).isEnabled()).isFalse());
    }

    @Test
    void applicationYmlActivatesTheSettingFromTheVariable() {
        runner.withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("FIDJU_PAYMENT_WAVE_QR_ENABLED=true")
                .run(context -> assertThat(context.getBean(WaveQrPaymentSetting.class).isEnabled()).isTrue());
    }
}
