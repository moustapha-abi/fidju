package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Relevés de kilométrage (L1-FLT-02, partie 5a), sans base : saisie ({@code OdometerReadingCreate},
 * {@code OdometerReadingCorrectionCreate}), relevé de remplacement et invalidation, curseur de la liste, recalcul de
 * l'échéance d'un plan périodique et masquage de la note et du motif.
 */
class OdometerReadingRulesTests {

    private static final UUID VEHICLE_ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final UUID READING_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000b1");
    private static final UUID REPLACEMENT_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000b2");
    private static final UUID SHIFT_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000c1");
    private static final UUID USER_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final UUID DRIVER_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a2");
    private static final Instant RECORDED_AT = Instant.parse("2026-11-06T07:00:00.123Z");
    private static final Instant NOW = Instant.parse("2026-11-06T09:00:00Z");
    private static final FleetActor.Author MANAGER = new FleetActor.Author(USER_ID, "FLEET_MANAGER");

    // ---------------------------------------------------------------- saisie

    @Test
    void theNoteIsOptionalBoundedAndStripped() {
        assertThat(FleetRules.odometerNote(null)).isNull();
        assertThat(FleetRules.odometerNote("   ")).isNull();
        assertThat(FleetRules.odometerNote("  Contrôle\nau garage  ")).isEqualTo("Contrôle\nau garage");
        assertThat(FleetRules.odometerNote("é".repeat(500))).hasSize(500);
        assertInvalid(() -> FleetRules.odometerNote("x".repeat(501)), "note");
        assertInvalid(() -> FleetRules.odometerNote("a\u0000b"), "note");
    }

    @Test
    void theReasonIsRequiredAndBounded() {
        assertThat(FleetRules.correctionReason("  Erreur de saisie ")).isEqualTo("Erreur de saisie");
        assertInvalid(() -> FleetRules.correctionReason(null), "reason");
        assertInvalid(() -> FleetRules.correctionReason(" \t "), "reason");
        assertInvalid(() -> FleetRules.correctionReason("x".repeat(501)), "reason");
        assertInvalid(() -> FleetRules.correctionReason("a\u0007b"), "reason");
    }

    @Test
    void theRecordedAtDefaultsToTheReceptionTimeAndIsTruncated() {
        assertThat(FleetRules.recordedAt(null, NOW)).isEqualTo(NOW);
        assertThat(FleetRules.recordedAt(Instant.parse("2026-11-01T08:00:00.123456Z"), NOW))
                .isEqualTo(Instant.parse("2026-11-01T08:00:00.123Z"));
        assertInvalid(() -> FleetRules.recordedAt(Instant.parse("+10000-01-01T00:00:00Z"), NOW), "recordedAt");
    }

    // ---------------------------------------------------------------- remplacement et invalidation

    @Test
    void aReplacementKeepsTheTimeAndTheOriginOfTheCorrectedReading() {
        OdometerReadingEntity start = OdometerReadingEntity.shift(READING_ID, VEHICLE_ID, SHIFT_ID,
                OdometerReadingSource.SHIFT_START, 99_999, new FleetActor.Author(DRIVER_ID, "DRIVER"), RECORDED_AT,
                RECORDED_AT);

        OdometerReading replacement =
                OdometerReadingEntity.replacement(REPLACEMENT_ID, start, 1_020, MANAGER, NOW).toView();

        assertThat(replacement.source()).isEqualTo(OdometerReadingSource.CORRECTION);
        assertThat(replacement.status()).isEqualTo(OdometerReadingStatus.VALID);
        assertThat(replacement.odometerKm()).isEqualTo(1_020);
        assertThat(replacement.recordedAt()).isEqualTo(RECORDED_AT);
        assertThat(replacement.shiftId()).isEqualTo(SHIFT_ID);
        assertThat(replacement.maintenanceRecordId()).isNull();
        assertThat(replacement.correctsReadingId()).isEqualTo(READING_ID);
        assertThat(replacement.recordedBy()).isEqualTo(new MaintenanceRecord.Actor(USER_ID, "FLEET_MANAGER", null));
    }

    @Test
    void anInvalidatedReadingCarriesWhoWhenWhyAndItsReplacement() {
        OdometerReadingEntity reading =
                OdometerReadingEntity.manual(READING_ID, VEHICLE_ID, 1_900, null, MANAGER, RECORDED_AT, RECORDED_AT);

        reading.invalidate("Erreur", MANAGER, NOW, REPLACEMENT_ID);

        OdometerReading view = reading.toView();
        assertThat(view.status()).isEqualTo(OdometerReadingStatus.INVALIDATED);
        assertThat(view.odometerKm()).isEqualTo(1_900);
        assertThat(view.invalidation()).isEqualTo(new OdometerReading.Invalidation(
                "Erreur", new MaintenanceRecord.Actor(USER_ID, "FLEET_MANAGER", null), NOW, REPLACEMENT_ID));
        assertThatThrownBy(() -> reading.invalidate("Encore", MANAGER, NOW, REPLACEMENT_ID))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aShiftReadingIsAStartOrAnEnd() {
        assertThatThrownBy(() -> OdometerReadingEntity.shift(READING_ID, VEHICLE_ID, SHIFT_ID,
                        OdometerReadingSource.MANUAL, 1, MANAGER, RECORDED_AT, RECORDED_AT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noteAndReasonNeverAppearInToString() {
        OdometerReadingEntity reading = OdometerReadingEntity.manual(
                READING_ID, VEHICLE_ID, 1_900, "Note de Moussa", MANAGER, RECORDED_AT, RECORDED_AT);
        reading.invalidate("Motif de Diallo", MANAGER, NOW, REPLACEMENT_ID);

        assertThat(reading.toView().toString()).doesNotContain("Moussa").doesNotContain("Diallo");
        assertThat(new NewOdometerReading(1L, "Note de Moussa", null).toString()).doesNotContain("Moussa");
        assertThat(new OdometerReadingController.CreateRequest(1L, "Note de Moussa", null).toString())
                .doesNotContain("Moussa");
        assertThat(new OdometerReadingController.CorrectionRequest(1L, "Motif de Diallo").toString())
                .doesNotContain("Diallo");
    }

    // ---------------------------------------------------------------- curseur

    @Test
    void theCursorKeepsTheRecordedAtTheOrderKeyAndTheIdAndRefusesOtherLists() {
        String cursor = FleetCursor.odometerReading(RECORDED_AT, REPLACEMENT_ID, READING_ID);
        assertThat(FleetCursor.readOdometerReading(cursor))
                .isEqualTo(new FleetCursor.OdometerKey(RECORDED_AT, REPLACEMENT_ID, READING_ID));
        assertThat(FleetCursor.readOdometerReading(null)).isNull();
        assertThat(FleetCursor.readOdometerReading("")).isNull();
        assertInvalid(() -> FleetCursor.readOdometerReading(FleetCursor.maintenanceRecord(RECORDED_AT, READING_ID)),
                "cursor");
        assertInvalid(() -> FleetCursor.readOdometerReading("illisible!"), "cursor");
        // Clé d'ordre absente ou illisible.
        assertInvalid(() -> FleetCursor.readOdometerReading(FleetCursor.tablet(RECORDED_AT, READING_ID)), "cursor");
        assertInvalid(() -> FleetCursor.readOdometerReading(encoded("o1:" + READING_ID + ":" + RECORDED_AT)),
                "cursor");
        assertInvalid(() -> FleetCursor.readOdometerReading(
                encoded("o1:" + READING_ID + ":" + RECORDED_AT + "|pas-un-uuid")), "cursor");
    }

    /** Un remplacement hérite de l'heure et de la clé d'ordre du relevé corrigé ; un relevé a son identifiant pour clé. */
    @Test
    void aReplacementInheritsTheOrderKeyOfTheCorrectedReading() {
        OdometerReadingEntity reading = OdometerReadingEntity.manual(
                READING_ID, VEHICLE_ID, 1_000, null, MANAGER, RECORDED_AT, RECORDED_AT);
        OdometerReadingEntity replacement =
                OdometerReadingEntity.replacement(REPLACEMENT_ID, reading, 1_050, MANAGER, NOW);
        OdometerReadingEntity second =
                OdometerReadingEntity.replacement(UUID.randomUUID(), replacement, 1_040, MANAGER, NOW);

        assertThat(reading.orderKey()).isEqualTo(READING_ID);
        assertThat(replacement.orderKey()).isEqualTo(READING_ID);
        assertThat(replacement.recordedAt()).isEqualTo(RECORDED_AT);
        assertThat(second.orderKey()).isEqualTo(READING_ID);
    }

    private static String encoded(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    // ---------------------------------------------------------------- échéance d'un plan

    @Test
    void correctingTheLastMaintenanceOfAPeriodicPlanRecomputesItsDueOdometer() {
        UUID record = UUID.randomUUID();
        LocalDate day = LocalDate.of(2026, 11, 5);
        MaintenancePlanEntity plan = MaintenancePlanEntity.create(UUID.randomUUID(),
                new NewMaintenancePlan(VEHICLE_ID, "Vidange", 1_500L, null, 1_000L, 90, null, null), NOW);
        plan.recordMaintenance(record, 15_100, day, NOW);

        assertThat(plan.maintenanceOdometerCorrected(UUID.randomUUID(), 1_510, day)).isFalse();
        assertThat(plan.maintenanceOdometerCorrected(record, 1_510, day)).isTrue();

        MaintenancePlan view = plan.toView(1_510, day);
        assertThat(view.dueOdometerKm()).isEqualTo(2_510L);
        // L'échéance par date ne dépend pas du kilométrage.
        assertThat(view.dueDate()).isEqualTo(day.plusDays(90));
    }

    @Test
    void aPlanWithoutKilometreIntervalOrAlreadyCompletedIsNotRecomputed() {
        UUID record = UUID.randomUUID();
        LocalDate day = LocalDate.of(2026, 11, 5);
        MaintenancePlanEntity byDate = MaintenancePlanEntity.create(UUID.randomUUID(),
                new NewMaintenancePlan(VEHICLE_ID, "Freins", null, day, null, 90, null, null), NOW);
        byDate.recordMaintenance(record, 1_000, day, NOW);
        assertThat(byDate.maintenanceOdometerCorrected(record, 900, day)).isFalse();

        MaintenancePlanEntity oneOff = MaintenancePlanEntity.create(UUID.randomUUID(),
                new NewMaintenancePlan(VEHICLE_ID, "Pneus", 5_000L, null, null, null, null, null), NOW);
        oneOff.recordMaintenance(record, 1_000, day, NOW);
        assertThat(oneOff.maintenanceOdometerCorrected(record, 900, day)).isFalse();
    }

    private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String field) {
        assertThatThrownBy(call).isInstanceOfSatisfying(FleetException.class, e -> {
            assertThat(e.code()).isEqualTo(FleetErrorCode.VALIDATION_ERROR);
            assertThat(e.field()).isEqualTo(field);
        });
    }
}
