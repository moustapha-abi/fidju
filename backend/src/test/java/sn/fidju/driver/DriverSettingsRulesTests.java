package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DriverSettingsRulesTests {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String value) {
        try {
            return value == null ? null : MAPPER.readTree(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    @Test
    void theContractMinimumsAreAccepted() {
        assertThat(DriverSettingsRules.settings(json("1"), json("0"))).isEqualTo(new DriverSettings(1, 0));
        assertThat(DriverSettingsRules.settings(json("2147483647"), json("2147483647")))
                .isEqualTo(new DriverSettings(Integer.MAX_VALUE, Integer.MAX_VALUE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "5.0", "\"5\"", "true", "null", "2147483648"})
    void anInvalidNoticeIsRefused(String value) {
        assertRefused(value, "0", "licenseExpiryNoticeDays");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "0.5", "\"0\"", "false", "null", "2147483648"})
    void anInvalidToleranceIsRefused(String value) {
        assertRefused("1", value, "plannedShiftToleranceMinutes");
    }

    @Test
    void anAbsentFieldIsRefused() {
        assertRefused(null, "0", "licenseExpiryNoticeDays");
        assertRefused("1", null, "plannedShiftToleranceMinutes");
    }

    private static void assertRefused(String notice, String tolerance, String field) {
        assertThatThrownBy(() -> DriverSettingsRules.settings(json(notice), json(tolerance)))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                });
    }
}
