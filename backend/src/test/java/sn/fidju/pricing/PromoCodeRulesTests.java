package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Règles de saisie des codes promotionnels, sans base ni Spring. */
class PromoCodeRulesTests {

    private static final String FIXED = "\"code\":\"abc-12\",\"discountType\":\"FIXED_AMOUNT\",\"discountAmountXof\":100,"
            + "\"validFrom\":\"2027-01-01T01:00:00+01:00\"";

    @Test
    void draftNormalizesTheCodeAndDefaultsToActiveWithoutLimits() {
        PromoCode.State state = PromoCodeRules.draft(json("{" + FIXED + "}"));

        assertThat(state.code()).isEqualTo("ABC-12");
        assertThat(state.discountAmountXof()).isEqualTo(100L);
        assertThat(state.discountPercent()).isNull();
        assertThat(state.validFrom()).isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
        assertThat(state.validUntil()).isNull();
        assertThat(state.maxTotalUses()).isNull();
        assertThat(state.maxUsesPerPassenger()).isNull();
        assertThat(state.active()).isTrue();
    }

    @ParameterizedTest(name = "{1} : {0}")
    @CsvSource(
            delimiter = ';',
            quoteCharacter = '`',
            value = {
                "\"code\":\"a b\";code",
                "\"code\":\"été\";code",
                "\"code\":\"ABCDEFGHIJKLMNOPQRSTUVWXYZ01234\";code",
                "\"code\":12;code",
                "\"discountType\":\"FREE\";discountType",
                "\"discountAmountXof\":0;discountAmountXof",
                "\"discountAmountXof\":100.0;discountAmountXof",
                "\"discountAmountXof\":\"100\";discountAmountXof",
                "\"discountPercent\":10;discountPercent",
                "\"discountPercent\":100;discountPercent",
                "\"validFrom\":\"2027-01-01\";validFrom",
                "\"validFrom\":\"+999999999-01-01T00:00:00Z\";validFrom",
                "\"validUntil\":\"2027-01-01T00:00:00Z\";validUntil",
                "\"validUntil\":null;validUntil",
                "\"maxTotalUses\":0;maxTotalUses",
                "\"maxUsesPerPassenger\":2147483648;maxUsesPerPassenger",
                "\"active\":\"true\";active",
                "\"description\":\"\\u0000\";description"
            })
    void draftRefusesInvalidValues(String override, String field) {
        // La dernière occurrence d'un champ l'emporte.
        assertInvalid(() -> PromoCodeRules.draft(json("{" + FIXED + "," + override + "}")), field);
    }

    @Test
    void percentageNeedsAPercentAndNoAmount() {
        String base = "\"code\":\"PROMO-P\",\"discountType\":\"PERCENTAGE\",\"validFrom\":\"2027-01-01T00:00:00Z\"";

        assertThat(PromoCodeRules.draft(json("{" + base + ",\"discountPercent\":99}")).discountPercent())
                .isEqualTo(99);
        assertInvalid(() -> PromoCodeRules.draft(json("{" + base + ",\"discountPercent\":100}")), "discountPercent");
        assertInvalid(() -> PromoCodeRules.draft(json("{" + base + "}")), "discountPercent");
        assertInvalid(
                () -> PromoCodeRules.draft(json("{" + base + ",\"discountPercent\":5,\"discountAmountXof\":5}")),
                "discountAmountXof");
    }

    @Test
    void changesKeepOnlyThePresentFieldsAndNullClearsAnOptionalOne() {
        PromoCode.State current = PromoCodeRules.draft(json("{" + FIXED + ",\"maxTotalUses\":5}"));

        Map<String, Object> changes = PromoCodeRules.changes(json("{\"maxTotalUses\":null,\"active\":false}"));
        PromoCode.State next = PromoCodeRules.apply(current, changes);

        assertThat(next.maxTotalUses()).isNull();
        assertThat(next.active()).isFalse();
        assertThat(next.discountAmountXof()).isEqualTo(100L);
        assertThat(next.code()).isEqualTo("ABC-12");
    }

    @Test
    void changesRefuseAnEmptyRequestANonNullableNullAndAnIncoherentResult() {
        PromoCode.State current = PromoCodeRules.draft(json("{" + FIXED + "}"));

        assertInvalid(() -> PromoCodeRules.changes(json("{}")), null);
        assertInvalid(() -> PromoCodeRules.changes(json("{\"code\":\"X\"}")), null);
        assertInvalid(() -> PromoCodeRules.changes(json("[]")), null);
        assertInvalid(() -> PromoCodeRules.changes(json("{\"active\":null}")), "active");
        assertInvalid(() -> PromoCodeRules.changes(json("{\"validFrom\":null}")), "validFrom");
        assertInvalid(
                () -> PromoCodeRules.apply(current, PromoCodeRules.changes(json("{\"discountPercent\":5}"))),
                "discountPercent");
        assertInvalid(
                () -> PromoCodeRules.apply(
                        current, PromoCodeRules.changes(json("{\"validUntil\":\"2026-12-31T00:00:00Z\"}"))),
                "validUntil");
    }

    @Test
    void theCodeHasAtLeastSixCharacters() {
        assertInvalid(() -> PromoCodeRules.draft(json("{" + FIXED + ",\"code\":\"ABCDE\"}")), "code");
        assertThat(PromoCodeRules.draft(json("{" + FIXED + ",\"code\":\"abcdef\"}")).code())
                .isEqualTo("ABCDEF");
    }

    @Test
    void aPercentageChangeStopsAtNinetyNine() {
        assertThat(PromoCodeRules.changes(json("{\"discountPercent\":99}"))).containsEntry("discountPercent", 99);
        assertInvalid(() -> PromoCodeRules.changes(json("{\"discountPercent\":100}")), "discountPercent");
    }

    @Test
    void aFixedAmountStaysBelowTheFare() {
        PromoCodeRules.requireAmountBelowFare(499L, 500L);
        PromoCodeRules.requireAmountBelowFare(null, 500L);
        assertInvalid(() -> PromoCodeRules.requireAmountBelowFare(500L, 500L), "discountAmountXof");
        assertInvalid(() -> PromoCodeRules.requireAmountBelowFare(501L, 500L), "discountAmountXof");
    }

    private static void assertInvalid(Runnable call, String field) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(PricingException.class, e -> {
                    assertThat(e.code()).isEqualTo(PricingErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                });
    }

    private static JsonNode json(String text) {
        try {
            return new ObjectMapper().readTree(text);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
