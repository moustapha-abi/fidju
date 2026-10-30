package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Saisie d'un plan d'entretien, modification partielle, vue du contrat, curseur et ordre de la liste ; sans base. */
class MaintenancePlanEntityTests {

    private static final UUID PLAN_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e1");
    private static final UUID OTHER_PLAN_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e2");
    private static final UUID VEHICLE_ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final Instant CREATED_AT = Instant.parse("2026-11-10T09:00:00.123Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 10);

    // ---------------------------------------------------------------- création

    @Test
    void aPlanByOdometerHasNoDateNoPeriodicityAndNoNoticeUnlessGiven() {
        MaintenancePlanEntity plan = MaintenancePlanEntity.create(PLAN_ID, byKm(5_000L), CREATED_AT);

        MaintenancePlan view = plan.toView(1_200, TODAY);

        assertThat(view.id()).isEqualTo(PLAN_ID);
        assertThat(view.vehicleId()).isEqualTo(VEHICLE_ID);
        assertThat(view.label()).isEqualTo("Vidange");
        assertThat(view.dueOdometerKm()).isEqualTo(5_000L);
        assertThat(view.dueDate()).isNull();
        // Aucune valeur par défaut inventée : périodicité et préavis restent absents.
        assertThat(view.intervalKm()).isNull();
        assertThat(view.intervalDays()).isNull();
        assertThat(view.noticeKm()).isNull();
        assertThat(view.noticeDays()).isNull();
        assertThat(view.remainingKm()).isEqualTo(3_800L);
        assertThat(view.dueStatus()).isEqualTo(MaintenanceDueStatus.UPCOMING);
        assertThat(view.active()).isTrue();
        assertThat(view.lastMaintenanceRecordId()).isNull();
        assertThat(view.createdAt()).isEqualTo(CREATED_AT);
    }

    @Test
    void aPlanByDateHasNoRemainingKm() {
        NewMaintenancePlan request =
                new NewMaintenancePlan(VEHICLE_ID, "Freins", null, LocalDate.of(2026, 12, 1), null, 90, null, 7);

        MaintenancePlan view = MaintenancePlanEntity.create(PLAN_ID, request, CREATED_AT).toView(1_200, TODAY);

        assertThat(view.dueDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(view.intervalDays()).isEqualTo(90);
        assertThat(view.noticeDays()).isEqualTo(7);
        assertThat(view.remainingKm()).isNull();
        assertThat(view.dueStatus()).isEqualTo(MaintenanceDueStatus.UPCOMING);
    }

    @Test
    void theLabelIsStripped() {
        NewMaintenancePlan request = new NewMaintenancePlan(VEHICLE_ID, "  Vidange  ", 5_000L, null, null, null, null,
                null);

        assertThat(MaintenancePlanEntity.create(PLAN_ID, request, CREATED_AT).toView(0, TODAY).label())
                .isEqualTo("Vidange");
    }

    @Test
    void aPlanWithoutAnyDueIsRefused() {
        NewMaintenancePlan request = new NewMaintenancePlan(VEHICLE_ID, "Vidange", null, null, 5_000L, 90, 500L, 7);

        assertThatThrownBy(() -> MaintenancePlanEntity.create(PLAN_ID, request, CREATED_AT))
                .isInstanceOfSatisfying(FleetException.class, e -> {
                    assertThat(e.code()).isEqualTo(FleetErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isNull();
                });
    }

    @Test
    void invalidFieldsAreRefusedWithTheirName() {
        assertInvalid(() -> create(new NewMaintenancePlan(null, "Vidange", 5_000L, null, null, null, null, null)),
                "vehicleId");
        assertInvalid(() -> create(new NewMaintenancePlan(VEHICLE_ID, null, 5_000L, null, null, null, null, null)),
                "label");
        assertInvalid(() -> create(new NewMaintenancePlan(VEHICLE_ID, "  ", 5_000L, null, null, null, null, null)),
                "label");
        assertInvalid(() -> create(new NewMaintenancePlan(VEHICLE_ID, "x".repeat(101), 5_000L, null, null, null, null,
                null)), "label");
        assertInvalid(() -> create(new NewMaintenancePlan(VEHICLE_ID, "Vid\nange", 5_000L, null, null, null, null,
                null)), "label");
        assertInvalid(() -> create(new NewMaintenancePlan(VEHICLE_ID, "Vidange", -1L, null, null, null, null, null)),
                "dueOdometerKm");
        assertInvalid(() -> create(new NewMaintenancePlan(VEHICLE_ID, "Vidange", 5_000L, null, 0L, null, null, null)),
                "intervalKm");
        assertInvalid(() -> create(new NewMaintenancePlan(VEHICLE_ID, "Vidange", 5_000L, null, null, 0, null, null)),
                "intervalDays");
        assertInvalid(() -> create(new NewMaintenancePlan(VEHICLE_ID, "Vidange", 5_000L, null, null, null, -1L, null)),
                "noticeKm");
        assertInvalid(() -> create(new NewMaintenancePlan(VEHICLE_ID, "Vidange", 5_000L, null, null, null, null, -1)),
                "noticeDays");
        assertInvalid(() -> create(new NewMaintenancePlan(VEHICLE_ID, "Vidange", null, LocalDate.of(10_000, 1, 1),
                null, null, null, null)), "dueDate");
    }

    @Test
    void boundsOfTheContractAreAccepted() {
        NewMaintenancePlan request = new NewMaintenancePlan(
                VEHICLE_ID, "x".repeat(100), 0L, LocalDate.of(9999, 12, 31), 1L, 1, 0L, 0);

        MaintenancePlan view = create(request).toView(0, TODAY);

        assertThat(view.dueOdometerKm()).isZero();
        assertThat(view.remainingKm()).isZero();
        assertThat(view.dueStatus()).isEqualTo(MaintenanceDueStatus.OVERDUE);
    }

    // ---------------------------------------------------------------- modification

    @Test
    void onlyPresentFieldsChangeAndChangedNamesAreReported() {
        MaintenancePlanEntity plan = create(byKm(5_000L));

        List<String> changed = plan.apply(MaintenancePlanChanges.none()
                .withLabel("Vidange moteur")
                .withNoticeKm(500L)
                .withDueDate(LocalDate.of(2027, 1, 15)));

        assertThat(changed).containsExactly("label", "dueDate", "noticeKm");
        MaintenancePlan view = plan.toView(4_600, TODAY);
        assertThat(view.label()).isEqualTo("Vidange moteur");
        assertThat(view.dueOdometerKm()).isEqualTo(5_000L);
        assertThat(view.dueDate()).isEqualTo(LocalDate.of(2027, 1, 15));
        assertThat(view.noticeKm()).isEqualTo(500L);
        assertThat(view.remainingKm()).isEqualTo(400L);
        assertThat(view.dueStatus()).isEqualTo(MaintenanceDueStatus.DUE_SOON);
    }

    @Test
    void sameValuesReportNoChange() {
        MaintenancePlanEntity plan = create(byKm(5_000L));

        assertThat(plan.apply(MaintenancePlanChanges.none().withLabel("Vidange").withDueOdometerKm(5_000L)
                        .withActive(true)))
                .isEmpty();
    }

    @Test
    void nullClearsAnOptionalField() {
        MaintenancePlanEntity plan = create(new NewMaintenancePlan(
                VEHICLE_ID, "Vidange", 5_000L, LocalDate.of(2027, 1, 15), 5_000L, 180, 500L, 7));

        List<String> changed = plan.apply(MaintenancePlanChanges.none()
                .withDueDate(null)
                .withIntervalKm(null)
                .withIntervalDays(null)
                .withNoticeKm(null)
                .withNoticeDays(null));

        assertThat(changed).containsExactly("dueDate", "intervalKm", "intervalDays", "noticeKm", "noticeDays");
        MaintenancePlan view = plan.toView(0, TODAY);
        assertThat(view.dueDate()).isNull();
        assertThat(view.intervalKm()).isNull();
        assertThat(view.intervalDays()).isNull();
        assertThat(view.noticeKm()).isNull();
        assertThat(view.noticeDays()).isNull();
        assertThat(view.dueOdometerKm()).isEqualTo(5_000L);
    }

    @Test
    void clearingTheLastDueIsRefusedAndLeavesThePlanUnchanged() {
        MaintenancePlanEntity plan = create(byKm(5_000L));

        assertThatThrownBy(() -> plan.apply(MaintenancePlanChanges.none().withLabel("Autre").withDueOdometerKm(null)))
                .isInstanceOfSatisfying(FleetException.class,
                        e -> assertThat(e.code()).isEqualTo(FleetErrorCode.VALIDATION_ERROR));

        MaintenancePlan view = plan.toView(0, TODAY);
        assertThat(view.label()).isEqualTo("Vidange");
        assertThat(view.dueOdometerKm()).isEqualTo(5_000L);
    }

    @Test
    void replacingOneDueByTheOtherIsAccepted() {
        MaintenancePlanEntity plan = create(byKm(5_000L));

        plan.apply(MaintenancePlanChanges.none().withDueOdometerKm(null).withDueDate(LocalDate.of(2027, 1, 15)));

        MaintenancePlan view = plan.toView(0, TODAY);
        assertThat(view.dueOdometerKm()).isNull();
        assertThat(view.remainingKm()).isNull();
        assertThat(view.dueDate()).isEqualTo(LocalDate.of(2027, 1, 15));
    }

    @Test
    void anInvalidChangeLeavesThePlanUnchanged() {
        MaintenancePlanEntity plan = create(byKm(5_000L));

        assertInvalid(() -> plan.apply(MaintenancePlanChanges.none().withLabel("Autre").withIntervalKm(0L)),
                "intervalKm");

        assertThat(plan.toView(0, TODAY).label()).isEqualTo("Vidange");
    }

    @Test
    void deactivationMakesThePlanInactiveAndReactivationRecomputesItsDue() {
        MaintenancePlanEntity plan = create(byKm(1_000L));

        assertThat(plan.apply(MaintenancePlanChanges.none().withActive(false))).containsExactly("active");
        MaintenancePlan inactive = plan.toView(1_200, TODAY);
        assertThat(inactive.active()).isFalse();
        assertThat(inactive.dueStatus()).isEqualTo(MaintenanceDueStatus.INACTIVE);
        assertThat(inactive.remainingKm()).isEqualTo(-200L);

        plan.apply(MaintenancePlanChanges.none().withActive(true));
        assertThat(plan.toView(1_200, TODAY).dueStatus()).isEqualTo(MaintenanceDueStatus.OVERDUE);
    }

    // ---------------------------------------------------------------- curseur et ordre de la liste

    @Test
    void planCursorReadsBackItsKey() {
        FleetCursor.PlanKey key = new FleetCursor.PlanKey(1, -250L, LocalDate.of(2026, 12, 1), PLAN_ID);

        String cursor = FleetCursor.plan(key);

        assertThat(cursor).matches("[A-Za-z0-9_-]+");
        assertThat(FleetCursor.readPlan(cursor)).isEqualTo(key);
    }

    @Test
    void planCursorKeepsAbsentDues() {
        FleetCursor.PlanKey key = new FleetCursor.PlanKey(4, null, null, PLAN_ID);

        assertThat(FleetCursor.readPlan(FleetCursor.plan(key))).isEqualTo(key);
    }

    @Test
    void emptyPlanCursorIsTheFirstPage() {
        assertThat(FleetCursor.readPlan(null)).isNull();
        assertThat(FleetCursor.readPlan("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "m1:0190d0a0-0000-7000-8000-0000000000e1:1|2",
        "m1:0190d0a0-0000-7000-8000-0000000000e1:9|2|",
        "m1:0190d0a0-0000-7000-8000-0000000000e1:-1||",
        "m1:0190d0a0-0000-7000-8000-0000000000e1:x||",
        "m1:0190d0a0-0000-7000-8000-0000000000e1:1|deux|",
        "m1:0190d0a0-0000-7000-8000-0000000000e1:1||2026-13-01",
        "m1:pas-un-uuid-0000-7000-8000-0000000000e1:1||",
        "v1:0190d0a0-0000-7000-8000-0000000000e1:ZG-001"
    })
    void malformedOrForeignPlanCursorsAreRefused(String raw) {
        String cursor = Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));

        assertInvalid(() -> FleetCursor.readPlan(cursor), "cursor");
    }

    @Test
    void aPlanCursorIsRefusedByTheVehicleList() {
        String cursor = FleetCursor.plan(new FleetCursor.PlanKey(0, 10L, null, PLAN_ID));

        assertInvalid(() -> FleetCursor.readVehicle(cursor), "cursor");
    }

    @Test
    void orderPutsTheMostUrgentFirstThenFewestKmThenNearestDateThenId() {
        List<FleetCursor.PlanKey> keys = new ArrayList<>(List.of(
                new FleetCursor.PlanKey(4, 10L, null, PLAN_ID),
                new FleetCursor.PlanKey(2, null, LocalDate.of(2026, 12, 1), PLAN_ID),
                new FleetCursor.PlanKey(2, 900L, null, PLAN_ID),
                new FleetCursor.PlanKey(2, 300L, LocalDate.of(2027, 1, 1), OTHER_PLAN_ID),
                new FleetCursor.PlanKey(2, 300L, LocalDate.of(2027, 1, 1), PLAN_ID),
                new FleetCursor.PlanKey(2, 300L, null, PLAN_ID),
                new FleetCursor.PlanKey(1, 400L, null, PLAN_ID),
                new FleetCursor.PlanKey(0, -50L, null, PLAN_ID)));

        keys.sort(MaintenancePlanService.ORDER);

        assertThat(keys).containsExactly(
                new FleetCursor.PlanKey(0, -50L, null, PLAN_ID),
                new FleetCursor.PlanKey(1, 400L, null, PLAN_ID),
                new FleetCursor.PlanKey(2, 300L, LocalDate.of(2027, 1, 1), PLAN_ID),
                new FleetCursor.PlanKey(2, 300L, LocalDate.of(2027, 1, 1), OTHER_PLAN_ID),
                new FleetCursor.PlanKey(2, 300L, null, PLAN_ID),
                new FleetCursor.PlanKey(2, 900L, null, PLAN_ID),
                new FleetCursor.PlanKey(2, null, LocalDate.of(2026, 12, 1), PLAN_ID),
                new FleetCursor.PlanKey(4, 10L, null, PLAN_ID));
    }

    // ---------------------------------------------------------------- outils

    private static NewMaintenancePlan byKm(Long dueOdometerKm) {
        return new NewMaintenancePlan(VEHICLE_ID, "Vidange", dueOdometerKm, null, null, null, null, null);
    }

    private static MaintenancePlanEntity create(NewMaintenancePlan request) {
        return MaintenancePlanEntity.create(PLAN_ID, request, CREATED_AT);
    }

    private static void assertInvalid(ThrowingCallable call, String field) {
        assertThatThrownBy(call).isInstanceOfSatisfying(FleetException.class, e -> {
            assertThat(e.code()).isEqualTo(FleetErrorCode.VALIDATION_ERROR);
            assertThat(e.field()).isEqualTo(field);
        });
    }
}
