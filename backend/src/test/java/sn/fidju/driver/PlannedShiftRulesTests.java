package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.Period;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.Role;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;
import sn.fidju.shared.PhoneNumber;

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
    void onlyAPlannedSlotWhoseStartIsNotReachedIsEditable() {
        // ADR 0038, point 1 : PLANNED et début encore postérieur à l'heure du cœur.
        assertThatCode(() -> PlannedShiftRules.requireUpcoming(PlannedShiftStatus.PLANNED, TEN, NINE))
                .doesNotThrowAnyException();
        assertThatCode(() -> PlannedShiftRules.requireUpcoming(PlannedShiftStatus.PLANNED, TEN, TEN.minusMillis(1)))
                .doesNotThrowAnyException();
        // Début atteint à la milliseconde près, commencé, ou passé (exposé MISSED).
        for (Instant now : List.of(TEN, TEN.plusMillis(1), TEN.plusSeconds(86_400))) {
            assertThatThrownBy(() -> PlannedShiftRules.requireUpcoming(PlannedShiftStatus.PLANNED, TEN, now))
                    .isInstanceOfSatisfying(DriverException.class, e -> {
                        assertThat(e.code()).isEqualTo(DriverErrorCode.PLANNED_SHIFT_NOT_EDITABLE);
                        assertThat(e.code().httpStatus()).isEqualTo(409);
                        assertThat(e.getMessage()).contains("début de ce créneau est atteint");
                    });
        }
        // Annulé (deuxième annulation comprise, ADR 0038, point 2) ou rattaché à un service, même à venir.
        for (PlannedShiftStatus status : Set.of(PlannedShiftStatus.CANCELLED, PlannedShiftStatus.STARTED)) {
            assertThatThrownBy(() -> PlannedShiftRules.requireUpcoming(status, TEN, NINE))
                    .isInstanceOfSatisfying(DriverException.class, e -> {
                        assertThat(e.code()).isEqualTo(DriverErrorCode.PLANNED_SHIFT_NOT_EDITABLE);
                        assertThat(e.code().httpStatus()).isEqualTo(409);
                    });
        }
    }

    @Test
    void aStartThatIsNotAfterTheCoreTimeIsInThePast() {
        assertThatCode(() -> PlannedShiftRules.requireStartInFuture(TEN, NINE)).doesNotThrowAnyException();
        assertThatCode(() -> PlannedShiftRules.requireStartInFuture(TEN, TEN.minusMillis(1)))
                .doesNotThrowAnyException();
        // À l'heure exacte du cœur, puis avant.
        for (Instant now : List.of(TEN, TEN.plusMillis(1))) {
            assertThatThrownBy(() -> PlannedShiftRules.requireStartInFuture(TEN, now))
                    .isInstanceOfSatisfying(DriverException.class, e -> {
                        assertThat(e.code()).isEqualTo(DriverErrorCode.PLANNED_SHIFT_START_IN_PAST);
                        assertThat(e.code().httpStatus()).isEqualTo(422);
                        assertThat(e.field()).isNull();
                    });
        }
    }

    @Test
    void onlyAnUpdateThatChangesTheNoteIsMarkedNoteChanged() {
        PlannedShiftEntity.Snapshot withNote = snapshot("Marché");
        PlannedShiftEntity.Snapshot otherNote = snapshot("Gare");
        PlannedShiftEntity.Snapshot withoutNote = snapshot(null);
        assertThat(PlannedShiftJournal.noteChanged(PlannedShiftJournal.Action.UPDATED, withNote, otherNote)).isTrue();
        assertThat(PlannedShiftJournal.noteChanged(PlannedShiftJournal.Action.UPDATED, withNote, withoutNote)).isTrue();
        assertThat(PlannedShiftJournal.noteChanged(PlannedShiftJournal.Action.UPDATED, withoutNote, withNote)).isTrue();
        assertThat(PlannedShiftJournal.noteChanged(PlannedShiftJournal.Action.UPDATED, withNote, snapshot("Marché")))
                .isFalse();
        assertThat(PlannedShiftJournal.noteChanged(PlannedShiftJournal.Action.CANCELLED, withNote, withNote)).isFalse();
    }

    @Test
    void theJournalStateCarriesEveryFieldButTheNote() {
        PlannedShiftJournal.JournalState state = PlannedShiftJournal.JournalState.of(snapshot("Marché"));
        assertThat(state).isEqualTo(new PlannedShiftJournal.JournalState(
                DRIVER, VEHICLE, NINE, TEN, PlannedShiftStatus.PLANNED, null));
        assertThat(Arrays.stream(PlannedShiftJournal.JournalState.class.getRecordComponents())
                        .map(RecordComponent::getName)
                        .toList())
                .containsExactly("driverId", "vehicleId", "startsAt", "endsAt", "status", "shiftId");
    }

    @Test
    void theJournalIsKeptTwelveMonthsByDefaultAndAnyPositivePeriodIsAccepted() {
        PlannedShiftJournalProperties twelveMonths = new PlannedShiftJournalProperties(Period.ofMonths(12));
        PlannedShiftJournalPurge purge = new PlannedShiftJournalPurge(null, twelveMonths, null);
        assertThat(purge.cutoff(Instant.parse("2026-11-10T06:00:00Z"))).isEqualTo(Instant.parse("2025-11-10T06:00:00Z"));
        // Mois calendaires en UTC : du 29 février au 28 février de l'année précédente.
        assertThat(purge.cutoff(Instant.parse("2028-02-29T00:00:00Z"))).isEqualTo(Instant.parse("2027-02-28T00:00:00Z"));
        for (Period invalid : new Period[] {null, Period.ZERO, Period.ofMonths(-12)}) {
            assertThatThrownBy(() -> new PlannedShiftJournalProperties(invalid))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("fidju.driver.planned-shift-journal.retention");
        }
    }

    private static PlannedShiftEntity.Snapshot snapshot(String note) {
        return new PlannedShiftEntity.Snapshot(DRIVER, VEHICLE, NINE, TEN, PlannedShiftStatus.PLANNED, null, note);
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

    // ---------------------------------------------------------------- chauffeur (issue #149)

    @Test
    void aSlotNeedsADriverAccountThatIsEnabled() {
        assertThatThrownBy(() -> PlannedShiftRules.requirePlannableDriver(null))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.RESOURCE_NOT_FOUND);
                    assertThat(e.code().httpStatus()).isEqualTo(404);
                    assertThat(e.getMessage()).isEqualTo("Chauffeur inconnu.");
                });
        assertThatThrownBy(() -> PlannedShiftRules.requirePlannableDriver(driver("Ibrahima", "Manga", false)))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.DRIVER_NOT_AVAILABLE);
                    assertThat(e.code().httpStatus()).isEqualTo(409);
                    assertThat(e.code().title()).isEqualTo("Chauffeur non disponible");
                    // Le détail ne reprend aucune donnée du compte.
                    assertThat(e.getMessage()).doesNotContain("Ibrahima", "Manga", "MAT-R001", "+221");
                });
        assertThatCode(() -> PlannedShiftRules.requirePlannableDriver(driver("Lamine", "Sagna", true)))
                .doesNotThrowAnyException();
    }

    @Test
    void theDisplayNameIsTheFirstNameThenTheLastName() {
        assertThat(PlannedShiftRules.displayName(driver("Lamine", "Sagna", true))).isEqualTo("Lamine Sagna");
        assertThat(PlannedShiftRules.displayName(driver("Marie-Louise", "Diédhiou Sané", false)))
                .isEqualTo("Marie-Louise Diédhiou Sané");
    }

    /** Revue de conformité C6 : nom du chauffeur pour un compte DRIVER seulement, nom de l'auteur pour le personnel. */
    @Test
    void namesAreGivenOnlyForTheMatchingKindOfAccount() {
        assertThat(PlannedShiftRules.driverName(account(Set.of(Role.DRIVER)))).isEqualTo("Awa Diatta");
        assertThat(PlannedShiftRules.driverName(account(Set.of(Role.DRIVER, Role.PASSENGER)))).isEqualTo("Awa Diatta");
        assertThat(PlannedShiftRules.driverName(account(Set.of(Role.PASSENGER)))).isNull();
        assertThat(PlannedShiftRules.driverName(account(Set.of(Role.FLEET_MANAGER)))).isNull();
        assertThat(PlannedShiftRules.driverName(account(Set.of()))).isNull();

        for (Role staff : List.of(Role.FLEET_MANAGER, Role.ADMIN, Role.OPERATOR, Role.SUPPORT, Role.DRIVER)) {
            assertThat(PlannedShiftRules.authorName(account(Set.of(staff)))).as("%s", staff).isEqualTo("Awa Diatta");
        }
        assertThat(PlannedShiftRules.authorName(account(Set.of(Role.PASSENGER, Role.ADMIN)))).isEqualTo("Awa Diatta");
        assertThat(PlannedShiftRules.authorName(account(Set.of(Role.PASSENGER)))).isNull();
        assertThat(PlannedShiftRules.authorName(account(Set.of()))).isNull();
    }

    @Test
    void theNamesOfAResponseDoNotPrintThemselves() {
        PlannedShiftViews.Names names = new PlannedShiftViews.Names(
                java.util.Map.of(DRIVER, "Lamine Sagna"), java.util.Map.of(VEHICLE, "Awa Diatta"));
        assertThat(names.toString()).doesNotContain("Lamine", "Sagna", "Awa", "Diatta");
        assertThat(PlannedShiftViews.Names.NONE.drivers()).isEmpty();
        assertThat(PlannedShiftViews.Names.NONE.authors()).isEmpty();
    }

    private static DirectoryUser account(Set<Role> roles) {
        return new DirectoryUser(
                DRIVER, PhoneNumber.of("+221770000003"), "Awa", "Diatta", null, roles, true, null);
    }

    @Test
    void theViewsDoNotPrintNames() {
        PlannedShiftViews.Actor actor = new PlannedShiftViews.Actor(DRIVER, "FLEET_MANAGER", "Awa Diatta");
        assertThat(actor.toString()).doesNotContain("Awa", "Diatta").contains(DRIVER.toString());
    }

    private static DirectoryUser driver(String firstName, String lastName, boolean enabled) {
        return new DirectoryUser(
                DRIVER,
                PhoneNumber.of("+221770000002"),
                firstName,
                lastName,
                null,
                Set.of(Role.DRIVER),
                enabled,
                "MAT-R001");
    }

    private static Vehicle vehicle(VehicleStatus status) {
        return new Vehicle(VEHICLE, "ZG-501", null, "Bajaj RE", 3, 0, status, null, NINE);
    }
}
