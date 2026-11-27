package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Même règle unique que les modules {@code ride} et {@code safety} (ADR 0069, décision 3). */
class PaymentReaderPassengerMaskDecisionTests {

    private static PaymentReader reader(String... authorities) {
        return new PaymentReader(UUID.randomUUID(), Set.of(authorities));
    }

    @Test
    void aDriverAloneGetsTheDriverView() {
        assertThat(reader("ROLE_DRIVER").hidesPassengerAccount()).isTrue();
    }

    @Test
    void aTokenCumulatingDriverAndABackOfficeRoleGetsTheDriverView() {
        // Option A (choix du product owner titulaire du 27 novembre 2026) : DRIVER l'emporte.
        for (String backOffice : Set.of("ROLE_OPERATOR", "ROLE_FLEET_MANAGER", "ROLE_SUPPORT", "ROLE_ADMIN")) {
            assertThat(reader("ROLE_DRIVER", backOffice).hidesPassengerAccount()).as(backOffice).isTrue();
        }
    }

    @Test
    void thePassengerIsNotConcerned() {
        assertThat(reader("ROLE_PASSENGER").hidesPassengerAccount()).isFalse();
    }
}
