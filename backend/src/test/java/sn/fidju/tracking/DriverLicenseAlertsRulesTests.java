package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sn.fidju.tracking.AlertRepository.DriverLicense;
import sn.fidju.tracking.DriverLicenseAlerts.Action;

/** Décision de l'alerte de permis d'après le permis à signaler et l'alerte non résolue. */
class DriverLicenseAlertsRulesTests {

    private static final DriverLicense LICENSE =
            new DriverLicense(UUID.randomUUID(), LocalDate.parse("2026-12-01"));

    @Test
    void theDecisionFollowsTheCurrentLicense() {
        assertThat(DriverLicenseAlerts.decide(null, null)).isEqualTo(Action.NONE);
        assertThat(DriverLicenseAlerts.decide(LICENSE, null)).isEqualTo(Action.OPEN);
        assertThat(DriverLicenseAlerts.decide(null, LICENSE)).isEqualTo(Action.RESOLVE);
        assertThat(DriverLicenseAlerts.decide(LICENSE, LICENSE)).isEqualTo(Action.NONE);
    }

    @Test
    void anotherPieceOrAnotherDateReplacesTheAlert() {
        DriverLicense otherPiece = new DriverLicense(UUID.randomUUID(), LICENSE.expiresOn());
        DriverLicense otherDate = new DriverLicense(LICENSE.driverDocumentId(), LICENSE.expiresOn().plusDays(1));

        assertThat(DriverLicenseAlerts.decide(otherPiece, LICENSE)).isEqualTo(Action.REPLACE);
        assertThat(DriverLicenseAlerts.decide(otherDate, LICENSE)).isEqualTo(Action.REPLACE);
    }
}
