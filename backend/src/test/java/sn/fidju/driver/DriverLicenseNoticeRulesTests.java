package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.OptionalInt;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Frontières de la règle d'alerte du permis, en jours. Préavis : valeurs d'essai, aucune valeur métier. */
class DriverLicenseNoticeRulesTests {

    private static final LocalDate TODAY = LocalDate.parse("2026-12-29");

    @ParameterizedTest(name = "préavis {1}, expire le {0} : {2}")
    @CsvSource({
        "2027-01-11, 12, false",
        "2027-01-10, 12, true",
        "2026-12-30, 1, true",
        "2026-12-31, 1, false",
        "2026-12-29, 1, true",
        "2020-01-01, 1, true",
        "2099-01-01, 2147483647, true"
    })
    void theNoticeIsReachedExactlyThatManyDaysBefore(LocalDate expiresOn, int noticeDays, boolean expected) {
        assertThat(DriverLicenseNoticeRules.needsAlert(expiresOn, TODAY, OptionalInt.of(noticeDays)))
                .isEqualTo(expected);
    }

    /** Question 121, option B : préavis jamais saisi, permis expiré seulement. */
    @ParameterizedTest(name = "sans préavis, expire le {0} : {1}")
    @CsvSource({"2026-12-28, true", "2026-12-29, false", "2026-12-30, false"})
    void withoutSettingsOnlyAnExpiredLicenseNeedsAnAlert(LocalDate expiresOn, boolean expected) {
        assertThat(DriverLicenseNoticeRules.needsAlert(expiresOn, TODAY, OptionalInt.empty())).isEqualTo(expected);
    }
}
