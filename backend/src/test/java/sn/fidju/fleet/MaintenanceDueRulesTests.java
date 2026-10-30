package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import sn.fidju.shared.BusinessZone;

/** Calcul de l'échéance d'un plan d'entretien ({@code remainingKm}, {@code dueStatus}), sans base. */
class MaintenanceDueRulesTests {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 10);
    private static final BusinessZone DAKAR = new BusinessZone(ZoneId.of("Africa/Dakar"));

    // ---------------------------------------------------------------- kilomètres restants

    @Test
    void remainingKmIsTheDueOdometerMinusTheVehicleOdometer() {
        assertThat(MaintenanceDueRules.remainingKm(5_000L, 1_200)).isEqualTo(3_800L);
        assertThat(MaintenanceDueRules.remainingKm(5_000L, 5_000)).isZero();
        assertThat(MaintenanceDueRules.remainingKm(5_000L, 5_250)).isEqualTo(-250L);
    }

    @Test
    void remainingKmIsNullWithoutAnOdometerDue() {
        assertThat(MaintenanceDueRules.remainingKm(null, 1_200)).isNull();
    }

    @Test
    void remainingKmDoesNotOverflowOnTheLargestDue() {
        assertThat(MaintenanceDueRules.remainingKm(Long.MAX_VALUE, 0)).isEqualTo(Long.MAX_VALUE);
    }

    // ---------------------------------------------------------------- par kilométrage

    @ParameterizedTest(name = "restant {0} km, préavis {1} km : {2}")
    @CsvSource(
            nullValues = "-",
            value = {
                // Sans préavis : UPCOMING jusqu'à l'échéance, OVERDUE dès qu'elle est atteinte.
                "1, -, UPCOMING",
                "0, -, OVERDUE",
                "-250, -, OVERDUE",
                // Préavis nul : comme sans préavis.
                "1, 0, UPCOMING",
                "0, 0, OVERDUE",
                // Préavis de 500 km : DUE_SOON de 500 à 1 km restants inclus.
                "501, 500, UPCOMING",
                "500, 500, DUE_SOON",
                "1, 500, DUE_SOON",
                "0, 500, OVERDUE",
                "-1, 500, OVERDUE"
            })
    void odometerDue(Long remainingKm, Long noticeKm, MaintenanceDueStatus expected) {
        assertThat(MaintenanceDueRules.status(true, remainingKm, noticeKm, null, null, TODAY)).isEqualTo(expected);
    }

    // ---------------------------------------------------------------- par date (jours calendaires)

    @ParameterizedTest(name = "échéance {0}, préavis {1} j : {2}")
    @CsvSource(
            nullValues = "-",
            value = {
                // Sans préavis : UPCOMING la veille, OVERDUE le jour même et après.
                "2026-11-11, -, UPCOMING",
                "2026-11-10, -, OVERDUE",
                "2026-11-09, -, OVERDUE",
                // Préavis nul : comme sans préavis.
                "2026-11-11, 0, UPCOMING",
                // Préavis de 7 jours : DUE_SOON de J-7 à J-1 inclus.
                "2026-11-18, 7, UPCOMING",
                "2026-11-17, 7, DUE_SOON",
                "2026-11-11, 7, DUE_SOON",
                "2026-11-10, 7, OVERDUE",
                // Changement de mois et d'année comptés en jours calendaires.
                "2027-01-01, 52, DUE_SOON",
                "2027-01-01, 51, UPCOMING"
            })
    void dateDue(LocalDate dueDate, Integer noticeDays, MaintenanceDueStatus expected) {
        assertThat(MaintenanceDueRules.status(true, null, null, dueDate, noticeDays, TODAY)).isEqualTo(expected);
    }

    @Test
    void largestNoticeAndFarthestDatesDoNotOverflow() {
        assertThat(MaintenanceDueRules.status(
                        true, null, null, LocalDate.of(9999, 12, 31), Integer.MAX_VALUE, LocalDate.of(1, 1, 1)))
                .isEqualTo(MaintenanceDueStatus.DUE_SOON);
        assertThat(MaintenanceDueRules.status(true, 1L, Long.MAX_VALUE, null, null, TODAY))
                .isEqualTo(MaintenanceDueStatus.DUE_SOON);
    }

    // ---------------------------------------------------------------- les deux : la première échéance atteinte compte

    @ParameterizedTest(name = "km {0} et date {1} : {2}")
    @CsvSource({
        "3800, 2026-11-10, OVERDUE",
        "0, 2027-06-01, OVERDUE",
        "300, 2027-06-01, DUE_SOON",
        "3800, 2026-11-12, DUE_SOON",
        "3800, 2027-06-01, UPCOMING"
    })
    void bothDuesTheMostAdvancedWins(long remainingKm, LocalDate dueDate, MaintenanceDueStatus expected) {
        assertThat(MaintenanceDueRules.status(true, remainingKm, 500L, dueDate, 7, TODAY)).isEqualTo(expected);
    }

    // ---------------------------------------------------------------- plan désactivé

    @Test
    void anInactivePlanIsInactiveWhateverItsDues() {
        assertThat(MaintenanceDueRules.status(false, -100L, null, LocalDate.of(2020, 1, 1), null, TODAY))
                .isEqualTo(MaintenanceDueStatus.INACTIVE);
        assertThat(MaintenanceDueRules.status(false, 10_000L, null, null, null, TODAY))
                .isEqualTo(MaintenanceDueStatus.INACTIVE);
    }

    @Test
    void urgencyOrdersOverdueThenDueSoonThenUpcomingThenCompletedThenInactive() {
        assertThat(MaintenanceDueStatus.values())
                .extracting(MaintenanceDueRules::urgency)
                .containsExactly(2, 1, 0, 3, 4);
    }

    // ---------------------------------------------------------------- date du jour dans le fuseau Africa/Dakar

    @Test
    void theDueDayStartsAtMidnightInDakar() {
        LocalDate due = LocalDate.of(2026, 11, 30);
        Clock lastMillisecondBefore = Clock.fixed(Instant.parse("2026-11-29T23:59:59.999Z"), ZoneOffset.UTC);
        Clock midnight = Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC);

        assertThat(MaintenanceDueRules.status(true, null, null, due, null, DAKAR.today(lastMillisecondBefore)))
                .isEqualTo(MaintenanceDueStatus.UPCOMING);
        assertThat(MaintenanceDueRules.status(true, null, null, due, null, DAKAR.today(midnight)))
                .isEqualTo(MaintenanceDueStatus.OVERDUE);
    }

    @Test
    void theNoticeStartsAtMidnightInDakar() {
        LocalDate due = LocalDate.of(2026, 11, 30);
        Clock eveOfNotice = Clock.fixed(Instant.parse("2026-11-22T23:59:59.999Z"), ZoneOffset.UTC);
        Clock firstNoticeDay = Clock.fixed(Instant.parse("2026-11-23T00:00:00Z"), ZoneOffset.UTC);

        assertThat(MaintenanceDueRules.status(true, null, null, due, 7, DAKAR.today(eveOfNotice)))
                .isEqualTo(MaintenanceDueStatus.UPCOMING);
        assertThat(MaintenanceDueRules.status(true, null, null, due, 7, DAKAR.today(firstNoticeDay)))
                .isEqualTo(MaintenanceDueStatus.DUE_SOON);
    }
}
