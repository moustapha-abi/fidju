package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import sn.fidju.shared.BusinessZone;

/**
 * Réévaluation quotidienne des échéances par date (L1-FLT-02, partie 6b), sans base : choix des plans selon la date du
 * jour du fuseau métier, frontière de minuit, plans ignorés, activation par propriété. Préavis et échéances : valeurs
 * d'essai, aucune valeur métier.
 */
class MaintenanceDueByDateReevaluationTests {

    private static final UUID VEHICLE_ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final Instant CREATED_AT = Instant.parse("2026-03-01T09:00:00Z");
    private static final BusinessZone DAKAR = new BusinessZone(ZoneId.of("Africa/Dakar"));

    /** Échéance le 20 mars, préavis de 9 jours : dans le préavis à partir du 11 mars. */
    private static final LocalDate DUE = LocalDate.of(2026, 3, 20);

    // ---------------------------------------------------------------- choix des plans selon la date du jour

    @ParameterizedTest(name = "{0} : retenu = {1}")
    @CsvSource({
        "2026-03-01, false",
        "2026-03-10, false", // veille du préavis
        "2026-03-11, true", // premier jour du préavis (DUE_SOON)
        "2026-03-19, true",
        "2026-03-20, true", // jour de l'échéance (OVERDUE)
        "2026-04-30, true" // échéance dépassée
    })
    void aPlanByDateIsSelectedFromTheFirstDayOfItsNotice(LocalDate today, boolean selected) {
        MaintenancePlanEntity plan = plan(null, DUE, null, 9);

        assertThat(MaintenanceDueByDateReevaluation.selectDueByDate(List.of(plan), today))
                .isEqualTo(selected ? List.of(plan.getId()) : List.of());
    }

    @ParameterizedTest(name = "préavis {0}")
    @CsvSource(value = {"NULL", "0"}, nullValues = "NULL")
    void withoutNoticeAPlanIsSelectedFromItsDueDay(Integer noticeDays) {
        MaintenancePlanEntity plan = plan(null, DUE, null, noticeDays);

        assertThat(MaintenanceDueByDateReevaluation.selectDueByDate(List.of(plan), DUE.minusDays(1))).isEmpty();
        assertThat(MaintenanceDueByDateReevaluation.selectDueByDate(List.of(plan), DUE))
                .containsExactly(plan.getId());
    }

    @Test
    void aPlanWithoutDueDateIsIgnoredEvenWithANoticeInDaysOrAKilometreDueAlreadyReached() {
        // Échéance par kilométrage seule, avec un préavis en jours : rien ne change avec le passage du temps.
        MaintenancePlanEntity byKm = plan(5_000L, null, 500L, 30);

        assertThat(MaintenanceDueByDateReevaluation.selectDueByDate(List.of(byKm), LocalDate.of(2030, 1, 1)))
                .isEmpty();
    }

    @Test
    void aPlanByKmAndDateIsSelectedOnItsDateOnly() {
        MaintenancePlanEntity both = plan(5_000L, DUE, 500L, 9);

        assertThat(MaintenanceDueByDateReevaluation.selectDueByDate(List.of(both), LocalDate.of(2026, 3, 10)))
                .isEmpty();
        assertThat(MaintenanceDueByDateReevaluation.selectDueByDate(List.of(both), LocalDate.of(2026, 3, 11)))
                .containsExactly(both.getId());
    }

    @Test
    void aDeactivatedPlanIsIgnored() {
        MaintenancePlanEntity plan = plan(null, DUE, null, 9);
        plan.apply(MaintenancePlanChanges.none().withActive(false));

        assertThat(MaintenanceDueByDateReevaluation.selectDueByDate(List.of(plan), DUE.plusDays(1))).isEmpty();
    }

    @Test
    void aCompletedPlanIsIgnored() {
        MaintenancePlanEntity plan = plan(null, DUE, null, 9);
        // Plan non périodique réalisé : terminé.
        assertThat(plan.recordMaintenance(UUID.randomUUID(), 1_000, DUE, CREATED_AT)).isTrue();

        assertThat(MaintenanceDueByDateReevaluation.selectDueByDate(List.of(plan), DUE.plusDays(1))).isEmpty();
    }

    @Test
    void aPeriodicPlanWhoseNextDueDateIsOutOfItsNoticeIsNoLongerSelected() {
        MaintenancePlanEntity plan = plan(null, DUE, null, 9);
        plan.apply(MaintenancePlanChanges.none().withIntervalDays(30));
        // Entretien réalisé le 12 mars : échéance suivante le 11 avril, préavis à partir du 2 avril.
        plan.recordMaintenance(UUID.randomUUID(), 1_000, LocalDate.of(2026, 3, 12), CREATED_AT);

        assertThat(MaintenanceDueByDateReevaluation.selectDueByDate(List.of(plan), LocalDate.of(2026, 3, 12)))
                .isEmpty();
        assertThat(MaintenanceDueByDateReevaluation.selectDueByDate(List.of(plan), LocalDate.of(2026, 4, 2)))
                .containsExactly(plan.getId());
    }

    @Test
    void onlyDuePlansAreSelectedInTheOrderOfTheirIdentifiers() {
        MaintenancePlanEntity later = plan(UUID.fromString("0190d0a0-0000-7000-8000-0000000000f3"), null,
                DUE, null, 9);
        MaintenancePlanEntity notYet = plan(UUID.fromString("0190d0a0-0000-7000-8000-0000000000f2"), null,
                DUE.plusDays(60), null, 9);
        MaintenancePlanEntity first = plan(UUID.fromString("0190d0a0-0000-7000-8000-0000000000f1"), null,
                DUE.minusDays(5), null, null);

        assertThat(MaintenanceDueByDateReevaluation.selectDueByDate(List.of(later, notYet, first), DUE))
                .containsExactly(first.getId(), later.getId());
    }

    // ---------------------------------------------------------------- date du jour : fuseau métier, minuit

    @Test
    void theDayChangesAtMidnightInTheBusinessZone() {
        MaintenancePlanEntity plan = plan(null, DUE, null, 9);
        MaintenancePlanRepository plans = repositoryWith(plan);

        // Africa/Dakar est à UTC+0, sans heure d'été : minuit à Dakar est minuit UTC.
        Recorder beforeMidnight = run(plans, "2026-03-10T23:59:59.999Z", DAKAR);
        assertThat(beforeMidnight.count).isZero();
        verify(beforeMidnight.reevaluation, never()).planChanged(any());

        Recorder atMidnight = run(plans, "2026-03-11T00:00:00Z", DAKAR);
        assertThat(atMidnight.count).isEqualTo(1);
        verify(atMidnight.reevaluation).planChanged(plan.getId());
    }

    @Test
    void theDateOfTheDayIsTakenInTheBusinessZoneNotInUtc() {
        MaintenancePlanEntity plan = plan(null, DUE, null, 9);
        MaintenancePlanRepository plans = repositoryWith(plan);
        // Fuseau à UTC+1, pour montrer que la date vient de fidju.business-zone et pas d'UTC : à 23:30 UTC le 10 mars,
        // il est déjà le 11 mars dans ce fuseau.
        BusinessZone utcPlusOne = new BusinessZone(ZoneOffset.ofHours(1));

        assertThat(run(plans, "2026-03-10T22:59:59Z", utcPlusOne).count).isZero();
        assertThat(run(plans, "2026-03-10T23:00:00Z", utcPlusOne).count).isEqualTo(1);
    }

    @Test
    void theScheduleRunsJustAfterMidnightInTheBusinessZone() throws NoSuchMethodException {
        Scheduled scheduled = MaintenanceDueByDateReevaluation.class
                .getMethod("reevaluateOnSchedule")
                .getAnnotation(Scheduled.class);

        assertThat(scheduled.cron()).isEqualTo("0 5 0 * * *");
        assertThat(scheduled.zone()).isEqualTo("${fidju.business-zone}");
    }

    // ---------------------------------------------------------------- activation

    @Test
    void disabledTheTaskReadsNothingOnScheduleNorAtStartup() {
        MaintenancePlanRepository plans = mock(MaintenancePlanRepository.class);
        MaintenanceDueReevaluation reevaluation = mock(MaintenanceDueReevaluation.class);
        MaintenanceDueByDateReevaluation task = task(plans, reevaluation, clock("2026-03-15T00:05:00Z"), DAKAR, false);

        task.reevaluateOnSchedule();
        task.reevaluateOnStartup();

        verifyNoInteractions(plans, reevaluation);
    }

    @Test
    void enabledTheTaskRunsOnScheduleAndAtStartup() {
        MaintenancePlanEntity plan = plan(null, DUE, null, 9);
        MaintenancePlanRepository plans = repositoryWith(plan);
        MaintenanceDueReevaluation reevaluation = mock(MaintenanceDueReevaluation.class);
        MaintenanceDueByDateReevaluation task = task(plans, reevaluation, clock("2026-03-15T00:05:00Z"), DAKAR, true);

        task.reevaluateOnStartup();
        task.reevaluateOnSchedule();

        InOrder order = inOrder(reevaluation);
        order.verify(reevaluation).planChanged(plan.getId());
        order.verify(reevaluation).planChanged(plan.getId());
    }

    @Test
    void aFailureAtStartupDoesNotStopTheCore() {
        MaintenancePlanRepository plans = mock(MaintenancePlanRepository.class);
        when(plans.findActiveNotCompletedWithDueDate()).thenThrow(new IllegalStateException("base indisponible"));
        MaintenanceDueByDateReevaluation task = task(
                plans, mock(MaintenanceDueReevaluation.class), clock("2026-03-15T00:05:00Z"), DAKAR, true);

        task.reevaluateOnStartup();

        verify(plans).findActiveNotCompletedWithDueDate();
    }

    // ---------------------------------------------------------------- outils

    private record Recorder(MaintenanceDueReevaluation reevaluation, int count) {}

    private static Recorder run(MaintenancePlanRepository plans, String instant, BusinessZone zone) {
        MaintenanceDueReevaluation reevaluation = mock(MaintenanceDueReevaluation.class);
        int count = task(plans, reevaluation, clock(instant), zone, true).reevaluate();
        return new Recorder(reevaluation, count);
    }

    private static MaintenanceDueByDateReevaluation task(
            MaintenancePlanRepository plans,
            MaintenanceDueReevaluation reevaluation,
            Clock clock,
            BusinessZone zone,
            boolean enabled) {
        // Gestionnaire de transactions simulé : TransactionTemplate exécute l'action entre getTransaction et commit.
        return new MaintenanceDueByDateReevaluation(
                plans, reevaluation, clock, zone, mock(PlatformTransactionManager.class), enabled);
    }

    private static MaintenancePlanRepository repositoryWith(MaintenancePlanEntity... plans) {
        MaintenancePlanRepository repository = mock(MaintenancePlanRepository.class);
        when(repository.findActiveNotCompletedWithDueDate()).thenReturn(List.of(plans));
        return repository;
    }

    private static Clock clock(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }

    private static MaintenancePlanEntity plan(Long dueOdometerKm, LocalDate dueDate, Long noticeKm, Integer noticeDays) {
        return plan(UUID.randomUUID(), dueOdometerKm, dueDate, noticeKm, noticeDays);
    }

    private static MaintenancePlanEntity plan(
            UUID id, Long dueOdometerKm, LocalDate dueDate, Long noticeKm, Integer noticeDays) {
        return MaintenancePlanEntity.create(
                id,
                new NewMaintenancePlan(VEHICLE_ID, "Vidange", dueOdometerKm, dueDate, null, null, noticeKm, noticeDays),
                CREATED_AT);
    }
}
