package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;

/**
 * Rejeu des routes {@code rateRide} et {@code triggerSafetyAlert}, réservées à {@code PASSENGER} et {@code DRIVER} (ADR 0069,
 * décision 3) : le rôle effectif de l'auteur décide, comme à la première réponse. Un jeton chauffeur qui porte aussi un
 * rôle du back-office reçoit le même rejeu masqué qu'un chauffeur seul ; un passager n'est pas touché.
 */
class SafetyPassengerMaskDecisionTests {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PASSENGER_ID = "0190d0a0-0000-7000-8000-00000000a001";
    private static final String ALERT_BY_DRIVER =
            "{\"passenger\":{\"id\":\"" + PASSENGER_ID + "\"},\"raisedBy\":{\"role\":\"DRIVER\"}}";
    private static final String ALERT_BY_PASSENGER =
            "{\"passenger\":{\"id\":\"" + PASSENGER_ID + "\"},\"raisedBy\":{\"userId\":\"" + PASSENGER_ID
                    + "\",\"role\":\"PASSENGER\"}}";
    private static final String RATING_BY_DRIVER =
            "{\"rater\":{\"role\":\"DRIVER\"},\"targetUserId\":\"" + PASSENGER_ID + "\"}";
    private static final String RATING_BY_PASSENGER =
            "{\"rater\":{\"role\":\"PASSENGER\"},\"targetUserId\":\"" + PASSENGER_ID + "\"}";

    private static SafetyCaller caller(Role... roles) {
        return new SafetyCaller(UUID.randomUUID(), Set.of(roles), UUID.randomUUID());
    }

    private static JsonNode json(String body) throws Exception {
        return JSON.readTree(body);
    }

    @Test
    void aDriverAloneGetsTheMaskedReplays() throws Exception {
        SafetyCaller driver = caller(Role.DRIVER);

        assertThat(SafetyRules.replayedFor(driver, json(ALERT_BY_DRIVER)).path("passenger").has("id"))
                .isFalse();
        JsonNode rating = SafetyRules.replayedFor(driver, json(RATING_BY_DRIVER));
        assertThat(rating.has("targetUserId")).isTrue();
        assertThat(rating.path("targetUserId").isNull()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void aDriverCumulatingABackOfficeRoleGetsTheSameMaskedReplays(Role backOffice) throws Exception {
        SafetyCaller cumulated = caller(Role.DRIVER, backOffice);

        assertThat(SafetyRules.replayedFor(cumulated, json(ALERT_BY_DRIVER)).path("passenger").has("id"))
                .isFalse();
        assertThat(SafetyRules.replayedFor(cumulated, json(RATING_BY_DRIVER))
                        .path("targetUserId")
                        .isNull())
                .isTrue();
    }

    @Test
    void aPassengerReplayIsUntouched() throws Exception {
        SafetyCaller passenger = caller(Role.PASSENGER);

        assertThat(SafetyRules.replayedFor(passenger, json(ALERT_BY_PASSENGER))).isEqualTo(json(ALERT_BY_PASSENGER));
        assertThat(SafetyRules.replayedFor(passenger, json(RATING_BY_PASSENGER))).isEqualTo(json(RATING_BY_PASSENGER));
    }

    @Test
    void aTokenCarryingBothRolesWhoActedAsPassengerReplaysItsResponseUntouched() throws Exception {
        SafetyCaller both = caller(Role.PASSENGER, Role.DRIVER);

        assertThat(SafetyRules.replayedFor(both, json(ALERT_BY_PASSENGER))).isEqualTo(json(ALERT_BY_PASSENGER));
        assertThat(SafetyRules.replayedFor(both, json(RATING_BY_PASSENGER))).isEqualTo(json(RATING_BY_PASSENGER));
    }
}
