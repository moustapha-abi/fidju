package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Règles de saisie des paramètres d'escalade (règle 66 A : de 1 à 3 numéros, sans doublon). Numéros fictifs. */
class SafetySettingsRulesTests {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode node(String json) {
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static SafetyException refusal(String timeout, String numbers) {
        return (SafetyException) catchThrowable(timeout, numbers);
    }

    private static Throwable catchThrowable(String timeout, String numbers) {
        return org.assertj.core.api.Assertions.catchThrowable(() -> SafetySettingsRules.settings(
                timeout == null ? null : node(timeout), numbers == null ? null : node(numbers)));
    }

    @Test
    void validValuesAreKeptInTheirOrder() {
        SafetyEscalationSettings settings =
                SafetySettingsRules.settings(node("45"), node("[\"+221770000002\",\"+221770000001\"]"));

        assertThat(settings.acknowledgementTimeoutSeconds()).isEqualTo(45);
        assertThat(settings.phoneNumbers().stream().map(n -> n.value()).toList())
                .containsExactly("+221770000002", "+221770000001");
    }

    @Test
    void threeNumbersAreTheMaximum() {
        assertThat(SafetySettingsRules.settings(node("1"), node("[\"+221770000001\",\"+221770000002\",\"+221770000003\"]"))
                        .phoneNumbers())
                .hasSize(3);
        SafetyException e = refusal(
                "1", "[\"+221770000001\",\"+221770000002\",\"+221770000003\",\"+221770000004\"]");
        assertThat(e.code()).isEqualTo(SafetyErrorCode.VALIDATION_ERROR);
        assertThat(e.field()).isEqualTo("escalationPhoneNumbers");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "\"45\"", "true", "null", "2147483648", "[]", "{}"})
    void anInvalidTimeoutIsRefused(String timeout) {
        SafetyException e = refusal(timeout, "[\"+221770000001\"]");
        assertThat(e.code()).isEqualTo(SafetyErrorCode.VALIDATION_ERROR);
        assertThat(e.field()).isEqualTo("acknowledgementTimeoutSeconds");
    }

    @Test
    void anAbsentTimeoutIsRefusedBeforeTheNumbers() {
        assertThat(refusal(null, null).field()).isEqualTo("acknowledgementTimeoutSeconds");
    }

    @Test
    void anAbsentOrEmptyListIsRefused() {
        assertThat(refusal("5", null).field()).isEqualTo("escalationPhoneNumbers");
        assertThat(refusal("5", "null").field()).isEqualTo("escalationPhoneNumbers");
        assertThat(refusal("5", "[]").field()).isEqualTo("escalationPhoneNumbers");
        assertThat(refusal("5", "\"+221770000001\"").field()).isEqualTo("escalationPhoneNumbers");
    }

    @ParameterizedTest
    @ValueSource(strings = {"+22177000000", "+2217700000011", "221770000001", "+221 770000001", "+33612345678", "770000001"})
    void aBadFormatIsRefusedWithItsPositionAndNeverItsValue(String number) {
        SafetyException e = refusal("5", "[\"+221770000001\",\"" + number + "\"]");

        assertThat(e.field()).isEqualTo("escalationPhoneNumbers[1]");
        assertThat(e.getMessage()).doesNotContain(number.replace("+", ""));
    }

    @Test
    void aNonTextNumberIsRefused() {
        assertThat(refusal("5", "[770000001]").field()).isEqualTo("escalationPhoneNumbers[0]");
        assertThat(refusal("5", "[null]").field()).isEqualTo("escalationPhoneNumbers[0]");
    }

    @Test
    void aDuplicateIsRefusedWithoutTheValue() {
        SafetyException e = refusal("5", "[\"+221770000001\",\"+221770000002\",\"+221770000001\"]");

        assertThat(e.field()).isEqualTo("escalationPhoneNumbers");
        assertThat(e.getMessage()).doesNotContain("770000001");
    }

    @Test
    void theFingerprintDependsOnTheOrderAndOnBothValues() {
        SafetyEscalationSettings a = SafetySettingsRules.settings(node("5"), node("[\"+221770000001\",\"+221770000002\"]"));
        SafetyEscalationSettings b = SafetySettingsRules.settings(node("5"), node("[\"+221770000002\",\"+221770000001\"]"));
        SafetyEscalationSettings c = SafetySettingsRules.settings(node("6"), node("[\"+221770000001\",\"+221770000002\"]"));

        assertThat(SafetySettingsRules.fingerprint(a)).isNotEqualTo(SafetySettingsRules.fingerprint(b));
        assertThat(SafetySettingsRules.fingerprint(a)).isNotEqualTo(SafetySettingsRules.fingerprint(c));
        assertThatThrownBy(() -> SafetySettingsRules.settings(node("5"), node("[\"x\"]")))
                .isInstanceOf(SafetyException.class);
    }
}
