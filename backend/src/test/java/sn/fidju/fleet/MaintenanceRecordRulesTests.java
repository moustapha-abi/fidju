package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Entretiens réalisés (L1-FLT-02, partie 3), sans base : saisie ({@code MaintenanceRecordCreate}), échéance suivante d'un
 * plan périodique, fin d'un plan ponctuel, curseur de la liste et masquage de la description.
 */
class MaintenanceRecordRulesTests {

    private static final UUID RECORD_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f1");
    private static final UUID PLAN_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e1");
    private static final UUID VEHICLE_ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final UUID USER_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final Instant NOW = Instant.parse("2026-11-10T09:00:00.123Z");
    private static final Instant PERFORMED_AT = Instant.parse("2026-11-09T23:30:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 10);
    private static final FleetActor.Author AUTHOR = new FleetActor.Author(USER_ID, "FLEET_MANAGER");

    // ---------------------------------------------------------------- saisie

    @Test
    void aValidRecordKeepsEveryFieldAndTheAuthor() {
        MaintenanceRecordEntity record = MaintenanceRecordEntity.create(
                RECORD_ID,
                new NewMaintenanceRecord(
                        VEHICLE_ID, PLAN_ID, Instant.parse("2026-11-09T23:30:00.123456789Z"), 5_100L, "  Vidange  "),
                AUTHOR,
                NOW);

        MaintenanceRecord view = record.toView();

        assertThat(view.id()).isEqualTo(RECORD_ID);
        assertThat(view.vehicleId()).isEqualTo(VEHICLE_ID);
        assertThat(view.maintenancePlanId()).isEqualTo(PLAN_ID);
        // Tronquée à la milliseconde (ADR 0015, point 2).
        assertThat(view.performedAt()).isEqualTo(Instant.parse("2026-11-09T23:30:00.123Z"));
        assertThat(view.odometerKm()).isEqualTo(5_100L);
        assertThat(view.description()).isEqualTo("Vidange");
        assertThat(view.recordedBy()).isEqualTo(new MaintenanceRecord.Actor(USER_ID, "FLEET_MANAGER", null));
        assertThat(view.createdAt()).isEqualTo(NOW);
    }

    @Test
    void aRecordWithoutPlanIsAnUnplannedRepair() {
        assertThat(record(null, 0L, "Réparation du phare").toView().maintenancePlanId()).isNull();
    }

    @Test
    void requiredFieldsAreReportedOneByOneInTheSchemaOrder() {
        expectInvalid(() -> create(new NewMaintenanceRecord(null, null, PERFORMED_AT, 1L, "x")), "vehicleId");
        expectInvalid(() -> create(new NewMaintenanceRecord(VEHICLE_ID, null, null, 1L, "x")), "performedAt");
        expectInvalid(() -> create(new NewMaintenanceRecord(VEHICLE_ID, null, PERFORMED_AT, null, "x")), "odometerKm");
        expectInvalid(() -> create(new NewMaintenanceRecord(VEHICLE_ID, null, PERFORMED_AT, -1L, "x")), "odometerKm");
        expectInvalid(() -> create(new NewMaintenanceRecord(VEHICLE_ID, null, PERFORMED_AT, 1L, null)), "description");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\n\t "})
    void aBlankDescriptionIsRefused(String description) {
        expectInvalid(() -> FleetRules.maintenanceDescription(description), "description");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Vidange\u0000", "\u0000", "Huile\u0007", "Freins\u001b[31m", "Pneus\u007f"})
    void controlCharactersOtherThanTabAndLineBreaksAreRefused(String description) {
        assertThatThrownBy(() -> FleetRules.maintenanceDescription(description))
                .isInstanceOfSatisfying(FleetException.class, e -> {
                    assertThat(e.code()).isEqualTo(FleetErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("description");
                    // Le message ne recopie pas la valeur.
                    assertThat(e.getMessage()).doesNotContain("Vidange", "Huile", "Freins", "Pneus");
                });
    }

    @Test
    void tabsAndLineBreaksAreKeptInsideAMultilineDescription() {
        assertThat(FleetRules.maintenanceDescription("Vidange\r\n\t- filtre changé\n- huile 10W40"))
                .isEqualTo("Vidange\r\n\t- filtre changé\n- huile 10W40");
    }

    @Test
    void theDescriptionIsLimitedTo2000CodePoints() {
        String max = "é".repeat(2_000);
        assertThat(FleetRules.maintenanceDescription(max)).isEqualTo(max);
        expectInvalid(() -> FleetRules.maintenanceDescription(max + "e"), "description");
        // Un caractère hors du plan multilingue de base compte pour un (maxLength de JSON Schema), pas pour deux.
        String emojis = "🔧".repeat(2_000);
        assertThat(FleetRules.maintenanceDescription(emojis)).isEqualTo(emojis);
        expectInvalid(() -> FleetRules.maintenanceDescription(emojis + "x"), "description");
    }

    @Test
    void performedAtStaysWithinRepresentableYears() {
        assertThat(FleetRules.performedAt(Instant.parse("9999-12-31T23:59:59.999999Z")))
                .isEqualTo(Instant.parse("9999-12-31T23:59:59.999Z"));
        assertThat(FleetRules.performedAt(Instant.parse("0001-01-01T00:00:00Z")))
                .isEqualTo(Instant.parse("0001-01-01T00:00:00Z"));
        expectInvalid(() -> FleetRules.performedAt(FleetRules.MAX_INSTANT.plusMillis(1)), "performedAt");
        expectInvalid(() -> FleetRules.performedAt(FleetRules.MIN_INSTANT.minusMillis(1)), "performedAt");
    }

    @Test
    void aFuturePerformedAtIsNotRefusedSinceNoRuleSaysSo() {
        assertThat(FleetRules.performedAt(NOW.plusSeconds(86_400))).isEqualTo(NOW.plusSeconds(86_400));
    }

    // ---------------------------------------------------------------- échéance suivante

    @Test
    void aNonPeriodicPlanHasNoNextDue() {
        assertThat(MaintenanceDueRules.nextDue(null, null, 5_100, TODAY)).isNull();
    }

    @Test
    void theNextDueStartsFromTheMaintenanceItself() {
        assertThat(MaintenanceDueRules.nextDue(3_000L, null, 5_100, TODAY))
                .isEqualTo(new MaintenanceDueRules.NextDue(8_100L, null));
        assertThat(MaintenanceDueRules.nextDue(null, 90, 5_100, TODAY))
                .isEqualTo(new MaintenanceDueRules.NextDue(null, LocalDate.of(2027, 2, 8)));
        assertThat(MaintenanceDueRules.nextDue(3_000L, 90, 5_100, TODAY))
                .isEqualTo(new MaintenanceDueRules.NextDue(8_100L, LocalDate.of(2027, 2, 8)));
    }

    @Test
    void aNextDueBeyondRepresentableValuesIsRefused() {
        expectInvalid(() -> MaintenanceDueRules.nextDue(Long.MAX_VALUE, null, 1, TODAY), "odometerKm");
        expectInvalid(
                () -> MaintenanceDueRules.nextDue(null, 2, 0, LocalDate.of(9999, 12, 30)), "performedAt");
        assertThat(MaintenanceDueRules.nextDue(null, 1, 0, LocalDate.of(9999, 12, 30)).dueDate())
                .isEqualTo(LocalDate.of(9999, 12, 31));
    }

    @Test
    void aCompletedPlanIsCompletedUnlessDeactivated() {
        assertThat(MaintenanceDueRules.status(true, true, -100L, null, null, null, TODAY))
                .isEqualTo(MaintenanceDueStatus.COMPLETED);
        assertThat(MaintenanceDueRules.status(false, true, null, null, null, null, TODAY))
                .isEqualTo(MaintenanceDueStatus.INACTIVE);
        assertThat(MaintenanceDueRules.status(true, false, -100L, null, null, null, TODAY))
                .isEqualTo(MaintenanceDueStatus.OVERDUE);
    }

    // ---------------------------------------------------------------- effet sur le plan

    @Test
    void aOneOffPlanIsCompletedByItsMaintenance() {
        MaintenancePlanEntity plan = plan(5_000L, null, null, null);

        boolean completed = plan.recordMaintenance(RECORD_ID, 5_100, TODAY, NOW);

        MaintenancePlan view = plan.toView(5_100, TODAY);
        assertThat(completed).isTrue();
        assertThat(plan.completed()).isTrue();
        assertThat(view.dueStatus()).isEqualTo(MaintenanceDueStatus.COMPLETED);
        assertThat(view.remainingKm()).isNull();
        // L'échéance réalisée reste lisible.
        assertThat(view.dueOdometerKm()).isEqualTo(5_000L);
        assertThat(view.lastMaintenanceRecordId()).isEqualTo(RECORD_ID);
        assertThat(view.active()).isTrue();
    }

    @Test
    void aPeriodicPlanGetsItsNextDueAndStaysOpen() {
        MaintenancePlanEntity plan = plan(5_000L, LocalDate.of(2026, 11, 1), 3_000L, 90);

        boolean completed = plan.recordMaintenance(RECORD_ID, 5_100, TODAY, NOW);

        MaintenancePlan view = plan.toView(5_100, TODAY);
        assertThat(completed).isFalse();
        assertThat(view.dueOdometerKm()).isEqualTo(8_100L);
        assertThat(view.dueDate()).isEqualTo(LocalDate.of(2027, 2, 8));
        assertThat(view.remainingKm()).isEqualTo(3_000L);
        assertThat(view.dueStatus()).isEqualTo(MaintenanceDueStatus.UPCOMING);
        assertThat(view.lastMaintenanceRecordId()).isEqualTo(RECORD_ID);
    }

    @Test
    void aSatisfiedDueWithoutPeriodicityIsRemoved() {
        // Échéance par kilométrage sans intervalKm, échéance par date tous les 30 jours.
        MaintenancePlanEntity plan = plan(5_000L, LocalDate.of(2026, 11, 1), null, 30);

        plan.recordMaintenance(RECORD_ID, 5_100, TODAY, NOW);

        MaintenancePlan view = plan.toView(5_100, TODAY);
        assertThat(view.dueOdometerKm()).isNull();
        assertThat(view.remainingKm()).isNull();
        assertThat(view.dueDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(view.dueStatus()).isEqualTo(MaintenanceDueStatus.UPCOMING);
    }

    @Test
    void anOverflowingNextDueLeavesThePlanUnchanged() {
        MaintenancePlanEntity plan = plan(5_000L, null, Long.MAX_VALUE, null);

        expectInvalid(() -> plan.recordMaintenance(RECORD_ID, 5_100, TODAY, NOW), "odometerKm");

        MaintenancePlan view = plan.toView(5_100, TODAY);
        assertThat(view.dueOdometerKm()).isEqualTo(5_000L);
        assertThat(view.lastMaintenanceRecordId()).isNull();
    }

    // ---------------------------------------------------------------- curseur

    @Test
    void theRecordCursorRoundTripsAndCarriesNoDescription() {
        String cursor = FleetCursor.maintenanceRecord(PERFORMED_AT, RECORD_ID);

        assertThat(FleetCursor.readMaintenanceRecord(cursor))
                .isEqualTo(new FleetCursor.RecordKey(PERFORMED_AT, RECORD_ID));
        assertThat(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8))
                .isEqualTo("r1:" + RECORD_ID + ":" + PERFORMED_AT);
        assertThat(FleetCursor.readMaintenanceRecord(null)).isNull();
        assertThat(FleetCursor.readMaintenanceRecord("")).isNull();
    }

    @Test
    void aCursorOfAnotherListOrUnreadableIsRefused() {
        expectInvalid(() -> FleetCursor.readMaintenanceRecord(FleetCursor.tablet(NOW, RECORD_ID)), "cursor");
        expectInvalid(() -> FleetCursor.readMaintenanceRecord("pas un curseur !"), "cursor");
        String badDate = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("r1:" + RECORD_ID + ":hier").getBytes(StandardCharsets.UTF_8));
        expectInvalid(() -> FleetCursor.readMaintenanceRecord(badDate), "cursor");
        expectInvalid(() -> FleetCursor.readTablet(FleetCursor.maintenanceRecord(NOW, RECORD_ID)), "cursor");
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void theDescriptionNeverAppearsInToString() {
        String secret = "Note confidentielle du garage";
        MaintenanceRecord view = record(PLAN_ID, 10L, secret).toView();
        NewMaintenanceRecord request = new NewMaintenanceRecord(VEHICLE_ID, PLAN_ID, PERFORMED_AT, 10L, secret);
        MaintenanceRecordController.CreateRequest body =
                new MaintenanceRecordController.CreateRequest(VEHICLE_ID, PLAN_ID, PERFORMED_AT, 10L, secret);

        assertThat(view.toString()).doesNotContain(secret).contains("description=***", RECORD_ID.toString());
        assertThat(request.toString()).doesNotContain(secret).contains("description=***");
        assertThat(body.toString()).doesNotContain(secret).contains("description=***");
    }

    // ---------------------------------------------------------------- outils

    private static MaintenanceRecordEntity record(UUID planId, long odometerKm, String description) {
        return create(new NewMaintenanceRecord(VEHICLE_ID, planId, PERFORMED_AT, odometerKm, description));
    }

    private static MaintenanceRecordEntity create(NewMaintenanceRecord request) {
        return MaintenanceRecordEntity.create(RECORD_ID, request, AUTHOR, NOW);
    }

    private static MaintenancePlanEntity plan(Long dueKm, LocalDate dueDate, Long intervalKm, Integer intervalDays) {
        return MaintenancePlanEntity.create(
                PLAN_ID,
                new NewMaintenancePlan(VEHICLE_ID, "Vidange", dueKm, dueDate, intervalKm, intervalDays, null, null),
                NOW);
    }

    private static void expectInvalid(ThrowingCallable call, String field) {
        assertThatThrownBy(call).isInstanceOfSatisfying(FleetException.class, e -> {
            assertThat(e.code()).isEqualTo(FleetErrorCode.VALIDATION_ERROR);
            assertThat(e.field()).isEqualTo(field);
        });
    }
}
