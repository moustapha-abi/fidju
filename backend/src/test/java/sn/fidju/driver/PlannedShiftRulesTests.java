package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;

/** Règles du planning, curseur, rôle de l'auteur et entité, sans base ni contexte Spring. */
class PlannedShiftRulesTests {

    private static final Instant NINE = Instant.parse("2026-11-10T09:00:00Z");
    private static final Instant TEN = Instant.parse("2026-11-10T10:00:00Z");
    private static final UUID DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000005a1");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000005a1");

    // ---------------------------------------------------------------- champs et période

    @Test
    void aMissingFieldIsAValidationErrorOnThatField() {
        assertThatThrownBy(() -> PlannedShiftRules.required("startsAt", null))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("startsAt");
                });
        assertThat(PlannedShiftRules.required("driverId", DRIVER)).isEqualTo(DRIVER);
    }

    @Test
    void theEndMustBeStrictlyAfterTheStart() {
        assertThatCode(() -> PlannedShiftRules.requirePeriod(NINE, TEN, "endsAt")).doesNotThrowAnyException();
        assertThatCode(() -> PlannedShiftRules.requirePeriod(NINE, NINE.plusMillis(1), "endsAt"))
                .doesNotThrowAnyException();
        for (Instant end : List.of(NINE, NINE.minusSeconds(1))) {
            assertThatThrownBy(() -> PlannedShiftRules.requirePeriod(NINE, end, "startsAt"))
                    .isInstanceOfSatisfying(DriverException.class, e -> {
                        assertThat(e.code()).isEqualTo(DriverErrorCode.VALIDATION_ERROR);
                        assertThat(e.field()).isEqualTo("startsAt");
                        assertThat(e.getMessage()).isEqualTo("La fin du créneau doit être postérieure à son début.");
                    });
        }
    }

    @Test
    void theNoteHasAtMost500CharactersCountedAsCodePoints() {
        assertThat(PlannedShiftRules.note(null)).isNull();
        assertThat(PlannedShiftRules.note("")).isEmpty();
        assertThat(PlannedShiftRules.note("a".repeat(500))).hasSize(500);
        // 500 émojis : 1 000 unités UTF-16, mais 500 caractères au sens de maxLength.
        String emojis = "🚕".repeat(500);
        assertThat(PlannedShiftRules.note(emojis)).isEqualTo(emojis);
        assertThatThrownBy(() -> PlannedShiftRules.note("a".repeat(501)))
                .isInstanceOfSatisfying(DriverException.class, e -> assertThat(e.field()).isEqualTo("note"));
    }

    // ---------------------------------------------------------------- véhicule et statut

    @Test
    void onlyARetiredVehicleIsRefused() {
        assertThatCode(() -> PlannedShiftRules.requireNotRetired(vehicle(VehicleStatus.ACTIVE)))
                .doesNotThrowAnyException();
        // MAINTENANCE n'est pas refusé : le contrat ne le prévoit pas (question ouverte de L1-DRV-04).
        assertThatCode(() -> PlannedShiftRules.requireNotRetired(vehicle(VehicleStatus.MAINTENANCE)))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> PlannedShiftRules.requireNotRetired(vehicle(VehicleStatus.RETIRED)))
                .isInstanceOfSatisfying(
                        DriverException.class,
                        e -> assertThat(e.code()).isEqualTo(DriverErrorCode.VEHICLE_NOT_AVAILABLE));
    }

    @Test
    void onlyAPlannedSlotIsEditable() {
        assertThatCode(() -> PlannedShiftRules.requireEditable(PlannedShiftStatus.PLANNED)).doesNotThrowAnyException();
        for (PlannedShiftStatus status : Set.of(PlannedShiftStatus.CANCELLED, PlannedShiftStatus.STARTED)) {
            assertThatThrownBy(() -> PlannedShiftRules.requireEditable(status))
                    .isInstanceOfSatisfying(DriverException.class, e -> {
                        assertThat(e.code()).isEqualTo(DriverErrorCode.PLANNED_SHIFT_NOT_EDITABLE);
                        assertThat(e.code().httpStatus()).isEqualTo(409);
                    });
        }
    }

    @Test
    void aPlannedSlotWhoseEndIsReachedIsMissed() {
        assertThat(PlannedShiftRules.status(PlannedShiftStatus.PLANNED, TEN, NINE)).isEqualTo(PlannedShiftStatus.PLANNED);
        assertThat(PlannedShiftRules.status(PlannedShiftStatus.PLANNED, TEN, TEN.minusMillis(1)))
                .isEqualTo(PlannedShiftStatus.PLANNED);
        assertThat(PlannedShiftRules.status(PlannedShiftStatus.PLANNED, TEN, TEN)).isEqualTo(PlannedShiftStatus.MISSED);
        assertThat(PlannedShiftRules.status(PlannedShiftStatus.PLANNED, NINE, TEN)).isEqualTo(PlannedShiftStatus.MISSED);
        assertThat(PlannedShiftRules.status(PlannedShiftStatus.CANCELLED, NINE, TEN))
                .isEqualTo(PlannedShiftStatus.CANCELLED);
        assertThat(PlannedShiftRules.status(PlannedShiftStatus.STARTED, NINE, TEN)).isEqualTo(PlannedShiftStatus.STARTED);
    }

    @Test
    void conflictsNameTheDriverOrTheVehicle() {
        assertThat(PlannedShiftRules.driverConflict().code()).isEqualTo(DriverErrorCode.PLANNED_SHIFT_CONFLICT);
        assertThat(PlannedShiftRules.driverConflict().getMessage()).contains("même chauffeur");
        assertThat(PlannedShiftRules.vehicleConflict().code()).isEqualTo(DriverErrorCode.PLANNED_SHIFT_CONFLICT);
        assertThat(PlannedShiftRules.vehicleConflict().getMessage()).contains("même véhicule");
        assertThat(DriverErrorCode.PLANNED_SHIFT_CONFLICT.httpStatus()).isEqualTo(409);
    }

    // ---------------------------------------------------------------- rôle de l'auteur

    @Test
    void theAuthorRoleComesFromTheTokenAuthorities() {
        assertThat(PlannedShiftAuthorRole.of(Set.of("ROLE_FLEET_MANAGER"))).isEqualTo(PlannedShiftAuthorRole.FLEET_MANAGER);
        assertThat(PlannedShiftAuthorRole.of(Set.of("ROLE_ADMIN"))).isEqualTo(PlannedShiftAuthorRole.ADMIN);
        assertThat(PlannedShiftAuthorRole.of(Set.of("ROLE_FLEET_MANAGER", "ROLE_ADMIN")))
                .isEqualTo(PlannedShiftAuthorRole.ADMIN);
        assertThatThrownBy(() -> PlannedShiftAuthorRole.of(Set.of("ROLE_OPERATOR")))
                .isInstanceOf(AccessDeniedException.class);
    }

    // ---------------------------------------------------------------- curseur

    @Test
    void theCursorRoundTrips() {
        UUID id = UUID.fromString("0190d0a0-0000-7000-8000-0000000005b1");
        Instant startsAt = Instant.parse("2026-11-10T09:30:00.123Z");
        PlannedShiftCursor.Key key = PlannedShiftCursor.read(PlannedShiftCursor.of(startsAt, id));
        assertThat(key.startsAt()).isEqualTo(startsAt);
        assertThat(key.id()).isEqualTo(id);
        assertThat(PlannedShiftCursor.read(null)).isNull();
        assertThat(PlannedShiftCursor.read("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"%%%", "cDE6eHg", "czE6MDE5MGQwYTAtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwNWIxOjIwMjYtMTEtMTBUMDk6MzA6MDBa"})
    void anUnreadableCursorOrOneFromAnotherListIsRefused(String cursor) {
        assertThatThrownBy(() -> PlannedShiftCursor.read(cursor))
                .isInstanceOfSatisfying(DriverException.class, e -> assertThat(e.field()).isEqualTo("cursor"));
    }

    @Test
    void aShiftCursorIsNotAPlannedShiftCursorAndConversely() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> PlannedShiftCursor.read(ShiftCursor.of(NINE, id))).isInstanceOf(DriverException.class);
        assertThatThrownBy(() -> ShiftCursor.read(PlannedShiftCursor.of(NINE, id))).isInstanceOf(DriverException.class);
    }

    @Test
    void aTooLongOrNonCanonicalCursorIsRefused() {
        assertThatThrownBy(() -> PlannedShiftCursor.read("a".repeat(513))).isInstanceOf(DriverException.class);
        String upperCaseId = "p1:0190D0A0-0000-7000-8000-0000000005B1:2026-11-10T09:30:00Z";
        String cursor = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(upperCaseId.getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> PlannedShiftCursor.read(cursor)).isInstanceOf(DriverException.class);
    }

    // ---------------------------------------------------------------- verrous

    @Test
    void lockKeysDifferBetweenDriverAndVehicleAndAreStable() {
        UUID same = UUID.randomUUID();
        assertThat(PlannedShiftLocks.driverKey(same)).isNotEqualTo(PlannedShiftLocks.vehicleKey(same));
        assertThat(PlannedShiftLocks.driverKey(same)).isEqualTo(PlannedShiftLocks.driverKey(same));
        assertThat(PlannedShiftLocks.driverKey(same)).isNotEqualTo(ShiftIdempotency.lockKey(same, same));
    }

    // ---------------------------------------------------------------- entité

    @Test
    void aNewSlotIsPlannedAndRescheduledOrCancelledOnlyWhilePlanned() {
        UUID author = UUID.randomUUID();
        PlannedShiftEntity slot = PlannedShiftEntity.create(
                UUID.randomUUID(), DRIVER, VEHICLE, NINE, TEN, "Marché", author, PlannedShiftAuthorRole.FLEET_MANAGER,
                NINE.minusSeconds(3_600));
        assertThat(slot.storedStatus()).isEqualTo(PlannedShiftStatus.PLANNED);
        assertThat(slot.isNew()).isTrue();
        assertThat(slot.snapshot())
                .isEqualTo(new PlannedShiftEntity.Snapshot(DRIVER, VEHICLE, NINE, TEN, PlannedShiftStatus.PLANNED, null,
                        "Marché"));

        UUID otherDriver = UUID.randomUUID();
        slot.reschedule(otherDriver, VEHICLE, NINE.plusSeconds(60), TEN.plusSeconds(60), null);
        assertThat(slot.driverId()).isEqualTo(otherDriver);
        assertThat(slot.startsAt()).isEqualTo(NINE.plusSeconds(60));
        assertThat(slot.note()).isNull();
        assertThatThrownBy(() -> slot.reschedule(DRIVER, VEHICLE, TEN, NINE, null))
                .isInstanceOf(IllegalArgumentException.class);

        slot.cancel();
        assertThat(slot.storedStatus()).isEqualTo(PlannedShiftStatus.CANCELLED);
        assertThatThrownBy(slot::cancel).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> slot.reschedule(DRIVER, VEHICLE, NINE, TEN, null))
                .isInstanceOf(IllegalStateException.class);
        assertThat(slot.createdById()).isEqualTo(author);
        assertThat(slot.createdByRole()).isEqualTo(PlannedShiftAuthorRole.FLEET_MANAGER);
    }

    @ParameterizedTest
    @EnumSource(PlannedShiftAuthorRole.class)
    void aSlotNeedsItsFields(PlannedShiftAuthorRole role) {
        assertThatThrownBy(() -> PlannedShiftEntity.create(
                        UUID.randomUUID(), null, VEHICLE, NINE, TEN, null, UUID.randomUUID(), role, NINE))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> PlannedShiftEntity.create(
                        UUID.randomUUID(), DRIVER, VEHICLE, TEN, TEN, null, UUID.randomUUID(), role, NINE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Vehicle vehicle(VehicleStatus status) {
        return new Vehicle(VEHICLE, "ZG-501", null, "Bajaj RE", 3, 0, status, null, NINE);
    }
}
