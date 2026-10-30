package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Règles de saisie du prix et de la taille de page, sans base. */
class FareRulesTests {

    private static final ObjectMapper JSON = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(strings = {"1", "500", "750", "9223372036854775807"})
    void wholeFrancsFromOneAreAccepted(String price) throws Exception {
        assertThat(FareRules.priceXof(JSON.readTree(price))).isEqualTo(Long.parseLong(price));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "-500", "2.5", "500.0", "1e3", "\"600\"", "true", "[600]", "{\"value\":600}",
        "9223372036854775808"})
    void anythingElseIsRefusedOnPriceXof(String price) throws Exception {
        JsonNode node = JSON.readTree(price);

        assertThatThrownBy(() -> FareRules.priceXof(node))
                .isInstanceOfSatisfying(PricingException.class, e -> assertThat(e.field()).isEqualTo("priceXof"));
    }

    @Test
    void absentOrNullPriceIsRequired() throws Exception {
        assertThatThrownBy(() -> FareRules.priceXof((JsonNode) null))
                .isInstanceOfSatisfying(PricingException.class, e -> assertThat(e.field()).isEqualTo("priceXof"));
        JsonNode explicitNull = JSON.readTree("null");
        assertThatThrownBy(() -> FareRules.priceXof(explicitNull))
                .isInstanceOfSatisfying(PricingException.class, e -> assertThat(e.field()).isEqualTo("priceXof"));
    }

    @Test
    void numericPriceBelowOneIsRefused() {
        assertThat(FareRules.priceXof(1L)).isEqualTo(1L);
        assertThatThrownBy(() -> FareRules.priceXof(0L)).isInstanceOf(PricingException.class);
        assertThatThrownBy(() -> FareRules.priceXof(-1L)).isInstanceOf(PricingException.class);
    }

    @Test
    void pageLimitDefaultsTo20AndStaysBetween1And100() {
        assertThat(FareRules.pageLimit(null)).isEqualTo(20);
        assertThat(FareRules.pageLimit(1)).isEqualTo(1);
        assertThat(FareRules.pageLimit(100)).isEqualTo(100);
        for (int invalid : new int[] {0, -1, 101}) {
            assertThatThrownBy(() -> FareRules.pageLimit(invalid))
                    .isInstanceOfSatisfying(PricingException.class, e -> assertThat(e.field()).isEqualTo("limit"));
        }
    }
}
