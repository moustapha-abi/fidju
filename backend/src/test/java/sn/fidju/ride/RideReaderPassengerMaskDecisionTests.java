package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sn.fidju.account.Role;

/**
 * Une seule règle décide de la vue du chauffeur (ADR 0069, décision 3) : {@code PassengerAccountMask#appliesTo}. Le
 * lecteur des courses l'applique à la première réponse comme au rejeu ; un jeton qui cumule {@code DRIVER} et un rôle du
 * back-office reçoit la vue du back-office (règle actuelle du cœur, décision de cumul posée au product owner titulaire).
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

    @Test
    void aTokenCumulatingDriverAndABackOfficeRoleKeepsTheBackOfficeView() {
        for (Role backOffice : Set.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT)) {
            RideReader cumulated = reader(Role.DRIVER, backOffice);

            assertThat(cumulated.hidesPassengerAccount()).as(backOffice.name()).isFalse();
            assertThat(cumulated.hidesAccountOf("PASSENGER")).isFalse();
        }
    }

    /** {@code ADMIN} ne lit pas les courses : cumulé avec {@code DRIVER}, il ne lève pas le masquage (revue de #439). */
    @Test
    void aTokenCumulatingDriverAndAdminKeepsTheDriverView() {
        RideReader cumulated = reader(Role.DRIVER, Role.ADMIN);

        assertThat(cumulated.hidesPassengerAccount()).isTrue();
        assertThat(cumulated.hidesPassengerAccount()).isEqualTo(cumulated.isDriverOnly());
        assertThat(cumulated.hidesAccountOf("PASSENGER")).isTrue();
    }

    @Test
    void thePassengerAndTheBackOfficeAreNotConcerned() {
        assertThat(reader(Role.PASSENGER).hidesPassengerAccount()).isFalse();
        assertThat(reader(Role.OPERATOR).hidesPassengerAccount()).isFalse();
    }
}
