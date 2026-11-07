package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.driver.PlannedShiftJournal.Author;
import sn.fidju.driver.PlannedShiftService.NewPlannedShift;
import sn.fidju.driver.PlannedShiftService.PlannedShiftChanges;
import sn.fidju.driver.PlannedShiftService.PlannedShiftFilter;
import sn.fidju.driver.PlannedShiftViews.PlannedShift;
import sn.fidju.driver.PlannedShiftViews.PlannedShiftPage;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;
import sn.fidju.shared.IdGenerator;
import sn.fidju.shared.PhoneNumber;

/**
 * {@link PlannedShiftService} sans base ni contexte Spring (issue #149) : contrôle du chauffeur à la création et à la
 * modification d'un créneau, par l'API publique {@link UserDirectory} du module Comptes, et noms des vues du
 * back-office lus en une seule requête.
 */
class PlannedShiftServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-10T06:00:00Z");
    private static final Instant EIGHT = Instant.parse("2026-11-10T08:00:00Z");
    private static final Instant NOON = Instant.parse("2026-11-10T12:00:00Z");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a1");
    private static final UUID SLOT = UUID.fromString("0190d0a0-0000-7000-8000-0000000007b1");

    private final PlannedShiftRepository plannedShifts = mock(PlannedShiftRepository.class);
    private final PlannedShiftLocks locks = mock(PlannedShiftLocks.class);
    private final PlannedShiftJournal journal = mock(PlannedShiftJournal.class);
    private final FleetService fleet = mock(FleetService.class);
    private final UserDirectory directory = mock(UserDirectory.class);
    private final IdGenerator ids = mock(IdGenerator.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final PlannedShiftService service = new PlannedShiftService(
            plannedShifts, locks, journal, fleet, directory, ids, Clock.fixed(NOW, ZoneOffset.UTC), entityManager);

    private final UUID managerId = UUID.randomUUID();
    private final Author manager = new Author(managerId, PlannedShiftAuthorRole.FLEET_MANAGER);
    private final UUID driverId = UUID.randomUUID();

    @BeforeEach
    void vehicleAndIds() {
        Vehicle vehicle = new Vehicle(VEHICLE, "ZG-701", "T7", "Bajaj RE", 3, 0, VehicleStatus.ACTIVE, null, NOW);
        when(fleet.lockVehicle(VEHICLE)).thenReturn(Optional.of(vehicle));
        when(fleet.getVehicle(VEHICLE)).thenReturn(vehicle);
        when(ids.newId()).thenReturn(SLOT);
        when(directory.findAllById(anyCollection())).thenReturn(List.of());
    }

    // ---------------------------------------------------------------- création

    @Test
    void anIdentifierThatIsNotADriverAccountIsNotFoundWithoutReadingTheAccount() {
        when(directory.isDriverAccount(driverId)).thenReturn(false);

        assertThatThrownBy(() -> service.create(newSlot(driverId), manager))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.RESOURCE_NOT_FOUND);
                    assertThat(e.getMessage()).isEqualTo("Chauffeur inconnu.");
                });
        // Le nom d'un passager ou d'un compte back-office n'est jamais lu.
        verify(directory, never()).findById(any());
        assertNothingWritten();
    }

    @Test
    void aDriverAccountMissingFromTheDirectoryIsNotFound() {
        when(directory.isDriverAccount(driverId)).thenReturn(true);
        when(directory.findById(driverId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(newSlot(driverId), manager))
                .isInstanceOfSatisfying(DriverException.class,
                        e -> assertThat(e.code()).isEqualTo(DriverErrorCode.RESOURCE_NOT_FOUND));
        assertNothingWritten();
    }

    @Test
    void aDisabledDriverIsNotAvailableAndTheVehicleIsNotLocked() {
        knownDriver(driverId, "Ibrahima", "Manga", false);

        assertThatThrownBy(() -> service.create(newSlot(driverId), manager))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.DRIVER_NOT_AVAILABLE);
                    assertThat(e.code().httpStatus()).isEqualTo(409);
                    assertThat(e.getMessage()).doesNotContain("Ibrahima", "Manga");
                });
        verify(fleet, never()).lockVehicle(any());
        assertNothingWritten();
    }

    @Test
    void aStartInThePastIsRefusedBeforeTheDriverIsRead() {
        NewPlannedShift past = new NewPlannedShift(driverId, VEHICLE, NOW.minusSeconds(60), NOON, null);

        assertThatThrownBy(() -> service.create(past, manager))
                .isInstanceOfSatisfying(DriverException.class,
                        e -> assertThat(e.code()).isEqualTo(DriverErrorCode.PLANNED_SHIFT_START_IN_PAST));
        verify(directory, never()).isDriverAccount(any());
    }

    @Test
    void anEnabledDriverReceivesTheSlotAndTheViewCarriesBothNames() {
        knownDriver(driverId, "Lamine", "Sagna", true);
        DirectoryUser author = user(managerId, "Awa", "Diatta", Role.FLEET_MANAGER, true);
        DirectoryUser driver = user(driverId, "Lamine", "Sagna", Role.DRIVER, true);
        when(directory.findAllById(Set.of(driverId, managerId))).thenReturn(List.of(driver, author));

        PlannedShift view = service.create(newSlot(driverId), manager);

        assertThat(view.driverName()).isEqualTo("Lamine Sagna");
        assertThat(view.createdBy().displayName()).isEqualTo("Awa Diatta");
        assertThat(view.createdBy().userId()).isEqualTo(managerId);
        // Les noms ne sortent pas par toString (journaux).
        assertThat(view.toString()).doesNotContain("Lamine", "Sagna", "Awa", "Diatta");
        verify(plannedShifts).saveAndFlush(any());
    }

    // ---------------------------------------------------------------- modification

    @Test
    void aNewDriverIsCheckedLikeAtCreation() {
        PlannedShiftEntity slot = storedSlot(driverId);
        UUID other = UUID.randomUUID();
        when(plannedShifts.findByIdForUpdate(SLOT)).thenReturn(Optional.of(slot));
        when(directory.isDriverAccount(other)).thenReturn(false);

        assertThatThrownBy(() -> service.update(SLOT, driverChange(other), manager))
                .isInstanceOfSatisfying(DriverException.class,
                        e -> assertThat(e.code()).isEqualTo(DriverErrorCode.RESOURCE_NOT_FOUND));

        knownDriver(other, "Ibrahima", "Manga", false);
        assertThatThrownBy(() -> service.update(SLOT, driverChange(other), manager))
                .isInstanceOfSatisfying(DriverException.class,
                        e -> assertThat(e.code()).isEqualTo(DriverErrorCode.DRIVER_NOT_AVAILABLE));

        assertThat(slot.driverId()).isEqualTo(driverId);
        assertNothingWritten();
    }

    @Test
    void anUnchangedDriverIsNotCheckedAgain() {
        PlannedShiftEntity slot = storedSlot(driverId);
        when(plannedShifts.findByIdForUpdate(SLOT)).thenReturn(Optional.of(slot));

        // Même chauffeur renvoyé dans le corps, désactivé ou non : aucun contrôle (question ouverte de l'issue #149).
        PlannedShift view = service.update(
                SLOT, new PlannedShiftChanges(driverId, null, null, null, true, "Gare"), manager);

        assertThat(view.note()).isEqualTo("Gare");
        verify(directory, never()).isDriverAccount(any());
        verify(directory, never()).findById(any());
        verify(plannedShifts).saveAndFlush(slot);
    }

    @Test
    void anEnabledNewDriverIsAccepted() {
        PlannedShiftEntity slot = storedSlot(driverId);
        UUID other = UUID.randomUUID();
        when(plannedShifts.findByIdForUpdate(SLOT)).thenReturn(Optional.of(slot));
        knownDriver(other, "Moussa", "Badji", true);
        when(directory.findAllById(Set.of(other, managerId)))
                .thenReturn(List.of(user(other, "Moussa", "Badji", Role.DRIVER, true)));

        PlannedShift view = service.update(SLOT, driverChange(other), manager);

        assertThat(view.driverId()).isEqualTo(other);
        assertThat(view.driverName()).isEqualTo("Moussa Badji");
        // Auteur absent de l'annuaire : pas de nom.
        assertThat(view.createdBy().displayName()).isNull();
    }

    // ---------------------------------------------------------------- lectures

    @Test
    @SuppressWarnings("unchecked")
    void aPageReadsTheNamesOnceForAllItems() {
        UUID otherDriver = UUID.randomUUID();
        List<PlannedShiftEntity> rows = List.of(storedSlot(driverId), storedSlot(otherDriver), storedSlot(driverId));
        TypedQuery<PlannedShiftEntity> query = mock(TypedQuery.class);
        when(entityManager.createQuery(anyString(), eq(PlannedShiftEntity.class))).thenReturn(query);
        when(query.setMaxResults(anyInt())).thenReturn(query);
        when(query.getResultList()).thenReturn(rows);
        when(directory.findAllById(anyCollection())).thenReturn(List.of(
                user(driverId, "Lamine", "Sagna", Role.DRIVER, true),
                user(otherDriver, "Moussa", "Badji", Role.DRIVER, false),
                user(managerId, "Awa", "Diatta", Role.FLEET_MANAGER, true)));

        PlannedShiftPage page = service.list(new PlannedShiftFilter(null, null, null, null, null), null, null);

        assertThat(page.items()).extracting(PlannedShift::driverName)
                .containsExactly("Lamine Sagna", "Moussa Badji", "Lamine Sagna");
        assertThat(page.items()).extracting(item -> item.createdBy().displayName()).containsOnly("Awa Diatta");
        ArgumentCaptor<Collection<UUID>> asked = ArgumentCaptor.forClass(Collection.class);
        verify(directory, times(1)).findAllById(asked.capture());
        assertThat(asked.getValue()).containsExactlyInAnyOrder(driverId, otherDriver, managerId);
        verify(directory, never()).findById(any());
    }

    /**
     * Revue de conformité C6 : un créneau historique enregistré avec l'identifiant d'un passager n'affiche pas son nom ;
     * l'auteur n'a de nom que s'il est du personnel. Un même compte peut être chauffeur d'un créneau sans que son nom
     * serve d'auteur ailleurs, et inversement.
     */
    @Test
    @SuppressWarnings("unchecked")
    void namesAreKeptOnlyForTheMatchingKindOfAccount() {
        UUID passenger = UUID.randomUUID();
        PlannedShiftEntity passengerSlot = PlannedShiftEntity.create(
                UUID.randomUUID(), passenger, VEHICLE, EIGHT, NOON, null, passenger,
                PlannedShiftAuthorRole.FLEET_MANAGER, NOW.minusSeconds(3_600));
        // Créneau dont le « chauffeur » est le compte du gestionnaire (sans rôle DRIVER).
        PlannedShiftEntity managerAsDriver = storedSlot(managerId);
        TypedQuery<PlannedShiftEntity> query = mock(TypedQuery.class);
        when(entityManager.createQuery(anyString(), eq(PlannedShiftEntity.class))).thenReturn(query);
        when(query.setMaxResults(anyInt())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of(passengerSlot, managerAsDriver));
        when(directory.findAllById(anyCollection())).thenReturn(List.of(
                user(passenger, "Binta", "Coly", Role.PASSENGER, true),
                user(managerId, "Awa", "Diatta", Role.FLEET_MANAGER, true)));

        PlannedShiftPage page = service.list(new PlannedShiftFilter(null, null, null, null, null), null, null);

        assertThat(page.items()).extracting(PlannedShift::driverName).containsExactly(null, null);
        assertThat(page.items()).extracting(item -> item.createdBy().displayName())
                .containsExactly(null, "Awa Diatta");
        verify(directory, times(1)).findAllById(anyCollection());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theTabletViewHasNoNamesAndDoesNotReadTheDirectory() {
        TypedQuery<PlannedShiftEntity> query = mock(TypedQuery.class);
        when(entityManager.createQuery(anyString(), eq(PlannedShiftEntity.class))).thenReturn(query);
        when(query.setMaxResults(anyInt())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of(storedSlot(driverId)));

        PlannedShiftPage page = service.listForDriver(driverId, null, null, null, null);

        assertThat(page.items()).singleElement().satisfies(item -> {
            assertThat(item.driverName()).isNull();
            assertThat(item.createdBy().displayName()).isNull();
        });
        verify(directory, never()).findAllById(anyCollection());
    }

    @Test
    void anEmptyPageDoesNotReadTheDirectory() {
        @SuppressWarnings("unchecked")
        TypedQuery<PlannedShiftEntity> query = mock(TypedQuery.class);
        when(entityManager.createQuery(anyString(), eq(PlannedShiftEntity.class))).thenReturn(query);
        when(query.setMaxResults(anyInt())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of());

        assertThat(service.list(new PlannedShiftFilter(null, null, null, null, null), null, null).items()).isEmpty();
        verify(directory, never()).findAllById(anyCollection());
    }

    // ---------------------------------------------------------------- outils

    private static NewPlannedShift newSlot(UUID driver) {
        return new NewPlannedShift(driver, VEHICLE, EIGHT, NOON, null);
    }

    private static PlannedShiftChanges driverChange(UUID driver) {
        return new PlannedShiftChanges(driver, null, null, null, false, null);
    }

    private PlannedShiftEntity storedSlot(UUID driver) {
        return PlannedShiftEntity.create(
                UUID.randomUUID(), driver, VEHICLE, EIGHT, NOON, null, managerId, PlannedShiftAuthorRole.FLEET_MANAGER,
                NOW.minusSeconds(3_600));
    }

    private void knownDriver(UUID id, String firstName, String lastName, boolean enabled) {
        when(directory.isDriverAccount(id)).thenReturn(true);
        when(directory.findById(id)).thenReturn(Optional.of(user(id, firstName, lastName, Role.DRIVER, enabled)));
    }

    private static DirectoryUser user(UUID id, String firstName, String lastName, Role role, boolean enabled) {
        return new DirectoryUser(
                id,
                PhoneNumber.of("+221770000001"),
                firstName,
                lastName,
                null,
                Set.of(role),
                enabled,
                role == Role.DRIVER ? "MAT-U001" : null);
    }

    private void assertNothingWritten() {
        verify(plannedShifts, never()).saveAndFlush(any());
        verify(journal, never()).record(any(), any(), any(), any(), any(), any());
        verify(locks, never()).lock(any(), any());
    }
}
