package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * Masquage de l'identifiant du compte passager dans la vue du chauffeur (ADR 0069, décision 3 ; contrat 3.15.0).
 * Identifiants et prénoms fictifs.
 */
class PassengerAccountMaskTests {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ACCOUNT = "0190d0a0-0000-7000-8000-00000000a001";

    private static JsonNode read(String json) throws Exception {
        return JSON.readTree(json);
    }

    @Test
    void thePassengerIdIsRemovedAndTheFirstNameStays() throws Exception {
        JsonNode masked = PassengerAccountMask.applyTo(
                read("{\"id\":\"r1\",\"passenger\":{\"id\":\"" + ACCOUNT + "\",\"displayName\":\"Awa\"}}"));

        assertThat(masked.path("passenger").has("id")).isFalse();
        assertThat(masked.path("passenger").path("displayName").asText()).isEqualTo("Awa");
        assertThat(masked.path("id").asText()).isEqualTo("r1");
    }

    @Test
    void aPassengerAuthorLosesItsUserIdButKeepsItsRole() throws Exception {
        JsonNode masked = PassengerAccountMask.applyTo(read("{\"cancellation\":{\"cancelledBy\":{\"userId\":\"" + ACCOUNT
                + "\",\"role\":\"PASSENGER\"}},\"items\":[{\"actor\":{\"userId\":\"" + ACCOUNT
                + "\",\"role\":\"PASSENGER\"}}],\"payment\":{\"recordedBy\":{\"userId\":\"" + ACCOUNT
                + "\",\"role\":\"PASSENGER\"}},\"raisedBy\":{\"userId\":\"" + ACCOUNT + "\",\"role\":\"PASSENGER\"}}"));

        assertThat(masked.at("/cancellation/cancelledBy").has("userId")).isFalse();
        assertThat(masked.at("/cancellation/cancelledBy/role").asText()).isEqualTo("PASSENGER");
        assertThat(masked.at("/items/0/actor").has("userId")).isFalse();
        assertThat(masked.at("/payment/recordedBy").has("userId")).isFalse();
        assertThat(masked.at("/raisedBy").has("userId")).isFalse();
        assertThat(masked.toString()).doesNotContain(ACCOUNT);
    }

    @Test
    void anAuthorWhoIsNotAPassengerIsNotTouched() throws Exception {
        JsonNode masked = PassengerAccountMask.applyTo(read("{\"actor\":{\"userId\":\"" + ACCOUNT
                + "\",\"role\":\"DRIVER\"},\"cancelledBy\":{\"userId\":\"" + ACCOUNT
                + "\",\"role\":\"OPERATOR\"},\"recordedBy\":{\"role\":\"SYSTEM\"}}"));

        assertThat(masked.at("/actor/userId").asText()).isEqualTo(ACCOUNT);
        assertThat(masked.at("/cancelledBy/userId").asText()).isEqualTo(ACCOUNT);
        assertThat(masked.at("/recordedBy").has("userId")).isFalse();
    }

    @Test
    void theTargetOfARatingGivenByADriverBecomesNull() throws Exception {
        JsonNode masked = PassengerAccountMask.applyTo(read(
                "{\"rater\":{\"userId\":\"d1\",\"role\":\"DRIVER\"},\"targetUserId\":\"" + ACCOUNT + "\",\"score\":5}"));

        assertThat(masked.has("targetUserId")).isTrue();
        assertThat(masked.path("targetUserId").isNull()).isTrue();
        assertThat(masked.path("rater").path("userId").asText()).isEqualTo("d1");
    }

    @Test
    void theTargetOfARatingGivenByAPassengerIsKept() throws Exception {
        JsonNode masked = PassengerAccountMask.applyTo(
                read("{\"rater\":{\"userId\":\"p1\",\"role\":\"PASSENGER\"},\"targetUserId\":\"d1\",\"score\":5}"));

        assertThat(masked.path("targetUserId").asText()).isEqualTo("d1");
    }

    @Test
    void maskingTwiceGivesTheSameTree() throws Exception {
        JsonNode once = PassengerAccountMask.applyTo(
                read("{\"passenger\":{\"id\":\"" + ACCOUNT + "\",\"displayName\":\"Awa\"},\"actor\":{\"userId\":\""
                        + ACCOUNT + "\",\"role\":\"PASSENGER\"}}"));
        JsonNode twice = PassengerAccountMask.applyTo(once.deepCopy());

        assertThat(twice).isEqualTo(once);
    }

    @Test
    void anAbsentPassengerOrScalarsAreLeftAlone() throws Exception {
        JsonNode body = read("{\"passenger\":null,\"n\":3}");

        assertThat(PassengerAccountMask.applyTo(body)).isEqualTo(read("{\"passenger\":null,\"n\":3}"));
        assertThat(PassengerAccountMask.applyTo(null)).isNull();
    }
}
