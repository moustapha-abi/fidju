package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Règles de saisie des paramètres de paiement (schéma {@code PaymentSettingsUpdate}), sans base. Les valeurs sont
 * celles des tests : le contrat n'en fixe aucune pour le délai.
 */
class PaymentSettingsRulesTests {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"1", "50", "2147483647"})
    void aTimeoutFromOneToInt32MaxIsAccepted(String value) {
        PaymentSettingsChange change = PaymentSettingsRules.change(json(value), null);

        assertThat(change.mobilePaymentTimeoutSeconds()).isEqualTo(Integer.parseInt(value));
        assertThat(change.unpaidRideListingDays()).isNull();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"0", "-1", "-2147483648", "2147483648", "9999999999999", "1.5", "2.0", "1e3", "\"30\"", "true", "[]", "{}", "null"})
    void anyOtherTimeoutIsRefusedWithTheFieldName(String value) {
        assertThatThrownBy(() -> PaymentSettingsRules.change(json(value), null))
                .isInstanceOfSatisfying(PaymentException.class, e -> {
                    assertThat(e.code()).isEqualTo(PaymentErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("mobilePaymentTimeoutSeconds");
                });
    }

    @Test
    void anAbsentTimeoutIsRefused() {
        assertThatThrownBy(() -> PaymentSettingsRules.change(null, json("30")))
                .isInstanceOfSatisfying(PaymentException.class, e -> {
                    assertThat(e.code()).isEqualTo(PaymentErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("mobilePaymentTimeoutSeconds");
                });
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"1", "90", "364"})
    void aListingDurationFromOneToThreeHundredSixtyFourIsAccepted(String value) {
        assertThat(PaymentSettingsRules.change(json("10"), json(value)).unpaidRideListingDays())
                .isEqualTo(Integer.parseInt(value));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"0", "-1", "365", "1000", "2147483648", "30.5", "30.0", "\"30\"", "false", "[]", "null"})
    void anyOtherListingDurationIsRefusedWithTheFieldName(String value) {
        assertThatThrownBy(() -> PaymentSettingsRules.change(json("10"), json(value)))
                .isInstanceOfSatisfying(PaymentException.class, e -> {
                    assertThat(e.code()).isEqualTo(PaymentErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("unpaidRideListingDays");
                });
    }

    @Test
    void theTimeoutIsCheckedBeforeTheListingDuration() {
        assertThatThrownBy(() -> PaymentSettingsRules.change(json("0"), json("0")))
                .isInstanceOfSatisfying(
                        PaymentException.class,
                        e -> assertThat(e.field()).isEqualTo("mobilePaymentTimeoutSeconds"));
    }

    @Test
    void theFingerprintDistinguishesAnAbsentListingDurationFromTheDecidedOne() {
        assertThat(new PaymentSettingsChange(30, null).fingerprint())
                .isNotEqualTo(new PaymentSettingsChange(30, 90).fingerprint());
        assertThat(new PaymentSettingsChange(30, 60).fingerprint()).isEqualTo("30:60");
    }

    @Test
    void aListingDurationOtherThanNinetyCarriesThePrivacyReminder() {
        assertThat(PaymentSettingsRules.warningFor(90)).isNull();
        assertThat(PaymentSettingsRules.warningFor(30))
                .contains("30 jours")
                .contains("politique de confidentialité")
                .contains("registre des traitements");
    }
}
