package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sn.fidju.account.Role;

/**
 * Même règle pour la première réponse et le rejeu (ADR 0069, décision 3) : un chauffeur seul reçoit la réponse masquée,
 * un jeton qui cumule {@code DRIVER} et un rôle du back-office reçoit la réponse telle quelle, aux deux moments.
 */
class SafetyPassengerMaskDecisionTests {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STORED =
            "{\"passenger\":{\"id\":\"0190d0a0-0000-7000-8000-00000000a001\"},\"raisedBy\":{\"role\":\"DRIVER\"}}";

    private static SafetyCaller caller(Role... roles) {
        return new SafetyCaller(UUID.randomUUID(), Set.of(roles), UUID.randomUUID());
    }

    private static JsonNode stored() throws Exception {
        return JSON.readTree(STORED);
    }

    @Test
    void aDriverAloneGetsTheMaskedReplay() throws Exception {
        SafetyCaller driver = caller(Role.DRIVER);

        assertThat(driver.hidesPassengerAccount()).isTrue();
        assertThat(SafetyRules.replayedFor(driver, stored()).path("passenger").has("id")).isFalse();
    }

    @Test
    void aTokenCumulatingDriverAndABackOfficeRoleGetsTheSameViewAsOnTheFirstResponse() throws Exception {
        SafetyCaller cumulated = caller(Role.DRIVER, Role.OPERATOR);

        assertThat(cumulated.hidesPassengerAccount()).isFalse();
        assertThat(SafetyRules.replayedFor(cumulated, stored())).isEqualTo(stored());
    }

    @Test
    void aPassengerReplayIsUntouched() throws Exception {
        SafetyCaller passenger = caller(Role.PASSENGER);

        assertThat(SafetyRules.replayedFor(passenger, stored())).isEqualTo(stored());
    }
}
