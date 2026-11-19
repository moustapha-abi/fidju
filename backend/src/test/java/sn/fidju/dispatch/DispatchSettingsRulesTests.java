package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Règles de saisie des paramètres d'attribution (schéma {@code DispatchSettings} : int32, minimum 1), sans base. */
class DispatchSettingsRulesTests {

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
    void anIntegerFromOneToInt32MaxIsAccepted(String value) {
        assertThat(DispatchSettingsRules.positiveInt("maxAttempts", json(value))).isEqualTo(Integer.parseInt(value));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"0", "-1", "-2147483648", "2147483648", "9999999999999", "1.5", "2.0", "1e3", "\"3\"", "true", "[]", "{}", "null"})
    void anythingElseIsRefusedWithTheFieldName(String value) {
        assertThatThrownBy(() -> DispatchSettingsRules.positiveInt("offerTimeoutSeconds", json(value)))
                .isInstanceOfSatisfying(DispatchException.class, e -> {
                    assertThat(e.code()).isEqualTo(DispatchErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("offerTimeoutSeconds");
                    // Texte fixe : la valeur reçue n'est jamais recopiée.
                    assertThat(e.getMessage()).doesNotContain(value.replace("\"", ""));
                });
    }

    @Test
    void anAbsentFieldIsRefused() {
        assertThatThrownBy(() -> DispatchSettingsRules.positiveInt("searchRadiusMeters", null))
                .isInstanceOfSatisfying(DispatchException.class, e -> {
                    assertThat(e.code()).isEqualTo(DispatchErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("searchRadiusMeters");
                });
    }

    @Test
    void theThreeValuesAreReadTogether() {
        assertThat(DispatchSettingsRules.settings(json("1500"), json("20"), json("3")))
                .isEqualTo(new DispatchSettings(1500, 20, 3));
    }

    static Stream<Arguments> oneInvalidField() {
        return Stream.of(
                Arguments.of(null, json("20"), json("3"), "searchRadiusMeters"),
                Arguments.of(json("1500"), json("0"), json("3"), "offerTimeoutSeconds"),
                Arguments.of(json("1500"), json("20"), json("-4"), "maxAttempts"),
                // Plusieurs champs invalides : le premier, dans l'ordre du schéma.
                Arguments.of(json("0"), json("0"), json("0"), "searchRadiusMeters"));
    }

    @ParameterizedTest(name = "{3}")
    @MethodSource("oneInvalidField")
    void oneInvalidFieldRefusesTheWholeSet(JsonNode radius, JsonNode timeout, JsonNode attempts, String field) {
        assertThatThrownBy(() -> DispatchSettingsRules.settings(radius, timeout, attempts))
                .isInstanceOfSatisfying(DispatchException.class, e -> assertThat(e.field()).isEqualTo(field));
    }

    @Test
    void theRecordRefusesAValueBelowOne() {
        assertThatThrownBy(() -> new DispatchSettings(0, 20, 3)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DispatchSettings(1500, -1, 3)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DispatchSettings(1500, 20, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
