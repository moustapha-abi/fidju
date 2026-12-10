package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.driver.CashHandoverViews.CashHandover;
import sn.fidju.driver.ShiftCollections.CashCollection;
import sn.fidju.driver.ShiftRideStatistics.ShiftRideCounts;
import sn.fidju.driver.ShiftViews.Shift;
import sn.fidju.driver.ShiftViews.ShiftSummary;
import sn.fidju.driver.ShiftViews.VehicleSummary;

/**
 * Remise de caisse (L1-DRV-02, partie 1) sans base ni contexte Spring : remise créée à la fermeture, récapitulatif du
 * service, vue du contrat, périmètre du lecteur, curseur de la liste et masquage du commentaire.
 */
class CashHandoverRulesTests {

    private static final UUID HANDOVER = UUID.randomUUID();
    private static final UUID SHIFT = UUID.randomUUID();
    private static final UUID DRIVER = UUID.randomUUID();
    private static final UUID VEHICLE = UUID.randomUUID();
    private static final Instant CLOSED_AT = Instant.parse("2026-11-05T18:00:00.123Z");

    // ---------------------------------------------------------------- création

    @Test
    void aHandoverIsCreatedPendingWithTheCashOfTheShift() {
        CashHandoverEntity handover = CashHandoverEntity.pending(
                HANDOVER, SHIFT, DRIVER, new CashCollection(2, 900L, 850L), CLOSED_AT);

        assertThat(handover.getId()).isEqualTo(HANDOVER);
        assertThat(handover.shiftId()).isEqualTo(SHIFT);
        assertThat(handover.driverId()).isEqualTo(DRIVER);
        assertThat(handover.status()).isEqualTo(CashHandoverStatus.PENDING_VALIDATION);
        assertThat(handover.cashRideCount()).isEqualTo(2);
        assertThat(handover.expectedAmountXof()).isEqualTo(900L);
        assertThat(handover.declaredAmountXof()).isEqualTo(850L);
        assertThat(handover.receivedAmountXof()).isNull();
        assertThat(handover.discrepancyXof()).isNull();
        assertThat(handover.comment()).isNull();
        assertThat(handover.validatedByUserId()).isNull();
        assertThat(handover.validatedByRole()).isNull();
        assertThat(handover.validatedAt()).isNull();
        assertThat(handover.createdAt()).isEqualTo(CLOSED_AT);
    }

    /** Sans course payée en espèces, la remise existe quand même, à montant attendu nul (ADR 0012). */
    @Test
    void aShiftWithoutCashGetsAZeroHandover() {
        CashHandoverEntity handover = CashHandoverEntity.pending(HANDOVER, SHIFT, DRIVER, CashCollection.NONE, CLOSED_AT);

        assertThat(handover.cashRideCount()).isZero();
        assertThat(handover.expectedAmountXof()).isZero();
        assertThat(handover.declaredAmountXof()).isZero();
        assertThat(handover.status()).isEqualTo(CashHandoverStatus.PENDING_VALIDATION);
    }

    @Test
    void creationRequiresEveryField() {
        assertThatThrownBy(() -> CashHandoverEntity.pending(null, SHIFT, DRIVER, CashCollection.NONE, CLOSED_AT))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CashHandoverEntity.pending(HANDOVER, null, DRIVER, CashCollection.NONE, CLOSED_AT))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CashHandoverEntity.pending(HANDOVER, SHIFT, null, CashCollection.NONE, CLOSED_AT))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CashHandoverEntity.pending(HANDOVER, SHIFT, DRIVER, null, CLOSED_AT))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CashHandoverEntity.pending(HANDOVER, SHIFT, DRIVER, CashCollection.NONE, null))
                .isInstanceOf(NullPointerException.class);
    }

    // ---------------------------------------------------------------- récapitulatif et vue

    @Test
    void theClosingSummaryGivesTheHandoverAndTheCashToHandOver() {
        CashHandoverEntity handover = CashHandoverEntity.pending(
                HANDOVER, SHIFT, DRIVER, new CashCollection(2, 900L, 850L), CLOSED_AT);
        Shift shift = new Shift(SHIFT, DRIVER, new VehicleSummary(VEHICLE, "ZG-001", null), ShiftStatus.CLOSED,
                CLOSED_AT.minusSeconds(36_000), CLOSED_AT, 1_000L, 1_010L, null, false, null);

        ShiftSummary summary = ShiftSummary.of(
                shift, ShiftRideCounts.NONE, handover.expectedAmountXof(), 0L, handover.getId());

        assertThat(summary.shift()).isEqualTo(shift);
        assertThat(summary.cashHandoverId()).isEqualTo(HANDOVER);
        assertThat(summary.cashCollectedXof()).isEqualTo(900L);
        assertThat(summary.mobileMoneyCollectedXof()).isZero();
        assertThat(summary.rideCount()).isZero();
        assertThat(summary.unpaidRideCount()).isZero();
    }

    @Test
    void theViewFollowsTheContractSchemaWithoutValidatorWhilePending() {
        VehicleSummary vehicle = new VehicleSummary(VEHICLE, "ZG-1234-A", "T01");
        CashHandover view = CashHandover.of(
                CashHandoverEntity.pending(HANDOVER, SHIFT, DRIVER, new CashCollection(1, 500L, 450L), CLOSED_AT),
                vehicle);

        assertThat(view).isEqualTo(new CashHandover(
                HANDOVER, SHIFT, DRIVER, vehicle, CashHandoverStatus.PENDING_VALIDATION, 1, 500L, 450L, null, null,
                null, null, null, CLOSED_AT));
    }

    @Test
    void toStringNeverShowsTheComment() {
        String comment = "Commentaire fictif 9Z";
        CashHandover view = new CashHandover(HANDOVER, SHIFT, DRIVER, null, CashHandoverStatus.VALIDATED, 1, 500L,
                500L, 450L, -50L, comment, new CashHandoverViews.Actor(UUID.randomUUID(), "FLEET_MANAGER"), CLOSED_AT,
                CLOSED_AT);

        assertThat(view.toString()).doesNotContain(comment).contains(HANDOVER.toString());
        assertThat(CashHandoverEntity.pending(HANDOVER, SHIFT, DRIVER, CashCollection.NONE, CLOSED_AT).toString())
                .contains(HANDOVER.toString())
                .contains("masqué");
    }

    // ---------------------------------------------------------------- périmètre du lecteur

    @Test
    void theFleetManagerAndTheAdministratorReadEveryHandover() {
        CashHandoverEntity handover = CashHandoverEntity.pending(HANDOVER, SHIFT, DRIVER, CashCollection.NONE, CLOSED_AT);
        for (String authority : Set.of("ROLE_FLEET_MANAGER", "ROLE_ADMIN")) {
            CashHandoverReader reader = CashHandoverReader.of(UUID.randomUUID(), Set.of(authority), VEHICLE);
            assertThat(reader.backOffice()).as(authority).isTrue();
            assertThat(reader.callingVehicleId()).as(authority).isNull();
            assertThat(reader.canRead(handover, UUID.randomUUID())).as(authority).isTrue();
        }
    }

    @Test
    void aDriverReadsOnlyHisOwnHandoverFromTheTabletOfItsVehicle() {
        CashHandoverEntity handover = CashHandoverEntity.pending(HANDOVER, SHIFT, DRIVER, CashCollection.NONE, CLOSED_AT);

        CashHandoverReader own = CashHandoverReader.of(DRIVER, Set.of("ROLE_DRIVER"), VEHICLE);
        assertThat(own.backOffice()).isFalse();
        assertThat(own.canRead(handover, VEHICLE)).isTrue();
        // Depuis la tablette d'un autre véhicule, ou d'une tablette libre.
        assertThat(own.canRead(handover, UUID.randomUUID())).isFalse();
        assertThat(CashHandoverReader.of(DRIVER, Set.of("ROLE_DRIVER"), null).canRead(handover, VEHICLE)).isFalse();
        // Un autre chauffeur, même depuis la tablette du véhicule.
        assertThat(CashHandoverReader.of(UUID.randomUUID(), Set.of("ROLE_DRIVER"), VEHICLE).canRead(handover, VEHICLE))
                .isFalse();
    }

    // ---------------------------------------------------------------- curseur

    @Test
    void theCursorRoundTrips() {
        UUID id = UUID.randomUUID();
        String cursor = CashHandoverCursor.of(CLOSED_AT, id);

        assertThat(CashHandoverCursor.read(cursor)).isEqualTo(new CashHandoverCursor.Key(CLOSED_AT, id));
        assertThat(CashHandoverCursor.read(null)).isNull();
        assertThat(CashHandoverCursor.read("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"pas un curseur !", "aDE6", "eA"})
    void anUnreadableCursorIsRefused(String cursor) {
        assertRefusedCursor(cursor);
    }

    @Test
    void aCursorOfAnotherListOrTooLongIsRefused() {
        assertRefusedCursor(ShiftCursor.of(CLOSED_AT, UUID.randomUUID()));
        assertRefusedCursor(encode("h1:" + UUID.randomUUID() + ":pas-une-date"));
        assertRefusedCursor(encode("h1:" + UUID.randomUUID().toString().toUpperCase() + ":" + CLOSED_AT));
        assertRefusedCursor("a".repeat(ShiftCursor.MAX_LENGTH + 1));
    }

    private static void assertRefusedCursor(String cursor) {
        assertThatThrownBy(() -> CashHandoverCursor.read(cursor))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("cursor");
                });
    }

    private static String encode(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }
}
