package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sn.fidju.account.Role;

/**
 * Une seule règle décide de la vue du chauffeur (ADR 0069, décision 3) : {@code PassengerAccountMask#appliesTo}. Le
 * lecteur des courses l'applique à la première réponse comme au rejeu ; un jeton qui porte {@code DRIVER} reçoit la vue du
 * chauffeur, même s'il porte aussi un rôle du back-office (option A, choix du product owner titulaire).
 */
class RideReaderPassengerMaskDecisionTests {

    private static RideReader reader(Role... roles) {
        return new RideReader(UUID.randomUUID(), Set.of(roles), UUID.randomUUID());
    }

    @Test
    void aDriverAloneGetsTheDriverView() {
        RideReader driver = reader(Role.DRIVER);

        assertThat(driver.hidesPassengerAccount()).isTrue();
        assertThat(driver.hidesPassengerAccount()).isEqualTo(driver.isDriverOnly());
        assertThat(driver.hidesAccountOf("PASSENGER")).isTrue();
        assertThat(driver.hidesAccountOf("OPERATOR")).isFalse();
    }

    /** Option A (choix du product owner titulaire du 27 novembre 2026) : un jeton qui porte {@code DRIVER} est masqué. */
    @Test
    void aTokenCumulatingDriverAndABackOfficeRoleGetsTheDriverView() {
        for (Role backOffice : Set.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN)) {
            RideReader cumulated = reader(Role.DRIVER, backOffice);

            assertThat(cumulated.hidesPassengerAccount()).as(backOffice.name()).isTrue();
            assertThat(cumulated.hidesAccountOf("PASSENGER")).as(backOffice.name()).isTrue();
            assertThat(cumulated.hidesAccountOf("OPERATOR")).as(backOffice.name()).isFalse();
        }
    }

    @Test
    void thePassengerAndTheBackOfficeAreNotConcerned() {
        assertThat(reader(Role.PASSENGER).hidesPassengerAccount()).isFalse();
        assertThat(reader(Role.OPERATOR).hidesPassengerAccount()).isFalse();
    }
}
