package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import sn.fidju.shared.IdGenerator;

/** Règles du service applicatif, dépôts simulés. */
class FleetServiceTests {

    private static final Instant NOW = Instant.parse("2026-10-28T09:00:00.123456Z");
    private static final Instant NOW_MILLIS = Instant.parse("2026-10-28T09:00:00.123Z");
    private static final UUID VEHICLE_ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final UUID OTHER_VEHICLE_ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000002");
    private static final UUID MANAGER_ID = UUID.fromString("5d1f0a8e-0000-4000-8000-0000000000b1");
    private static final UUID READING_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e1");
    private static final UUID TABLET_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final UUID OTHER_TABLET_ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a2");

    private final VehicleRepository vehicles = mock(VehicleRepository.class);
    private final TabletRepository tablets = mock(TabletRepository.class);
    private final IdGenerator ids = mock(IdGenerator.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<VehicleShiftGuard> guards = mock(ObjectProvider.class);
    private final VehicleShiftGuard guard = mock(VehicleShiftGuard.class);

    private final org.springframework.context.ApplicationEventPublisher events =
            mock(org.springframework.context.ApplicationEventPublisher.class);
    private final OdometerLedger odometerLedger = mock(OdometerLedger.class);

    private FleetService service;

    @BeforeEach
    void setUp() {
        when(guards.orderedStream()).thenAnswer(invocation -> Stream.of(guard));
        when(vehicles.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(tablets.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        service = new FleetService(
                vehicles, tablets, ids, Clock.fixed(NOW, ZoneOffset.UTC), guards, events, odometerLedger);
        signIn(MANAGER_ID.toString(), "ROLE_FLEET_MANAGER");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String subject, String authority) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(subject).build();
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(authority))));
    }

    // ---------------------------------------------------------------- véhicules

    @Test
    void createdVehicleGetsAGeneratedIdAndATruncatedCreationDate() {
        when(ids.newId()).thenReturn(VEHICLE_ID);

        Vehicle created = service.createVehicle(FleetEntitiesTests.vehicle());

        assertThat(created.id()).isEqualTo(VEHICLE_ID);
        assertThat(created.createdAt()).isEqualTo(Instant.parse("2026-10-28T09:00:00.123Z"));
        assertThat(created.tabletId()).isNull();
        verify(vehicles).saveAndFlush(any());
    }

    /** Décision du product owner (issue #123) : le kilométrage de départ est le premier relevé valide, saisie MANUAL. */
    @Test
    void createdVehicleRecordsItsStartingOdometerAsAManualReadingByTheCreator() {
        when(ids.newId()).thenReturn(VEHICLE_ID, READING_ID);

        Vehicle created = service.createVehicle(FleetEntitiesTests.vehicle());

        ArgumentCaptor<VehicleEntity> vehicle = ArgumentCaptor.forClass(VehicleEntity.class);
        ArgumentCaptor<OdometerReadingEntity> reading = ArgumentCaptor.forClass(OdometerReadingEntity.class);
        verify(odometerLedger).append(vehicle.capture(), reading.capture());
        assertThat(vehicle.getValue().getId()).isEqualTo(VEHICLE_ID);
        OdometerReading view = reading.getValue().toView();
        assertThat(view.id()).isEqualTo(READING_ID);
        assertThat(view.vehicleId()).isEqualTo(VEHICLE_ID);
        assertThat(view.odometerKm()).isEqualTo(1200);
        assertThat(view.source()).isEqualTo(OdometerReadingSource.MANUAL);
        assertThat(view.status()).isEqualTo(OdometerReadingStatus.VALID);
        assertThat(view.recordedBy().userId()).isEqualTo(MANAGER_ID);
        assertThat(view.recordedBy().role()).isEqualTo("FLEET_MANAGER");
        assertThat(view.note()).isNull();
        assertThat(view.shiftId()).isNull();
        assertThat(view.maintenanceRecordId()).isNull();
        assertThat(view.correctsReadingId()).isNull();
        // Horodatage : celui de la création du véhicule.
        assertThat(view.recordedAt()).isEqualTo(created.createdAt()).isEqualTo(NOW_MILLIS);
    }

    @Test
    void anAdministratorCreatingAVehicleSignsTheInitialReadingAsAdmin() {
        signIn(MANAGER_ID.toString(), "ROLE_ADMIN");
        when(ids.newId()).thenReturn(VEHICLE_ID, READING_ID);

        service.createVehicle(FleetEntitiesTests.vehicle());

        ArgumentCaptor<OdometerReadingEntity> reading = ArgumentCaptor.forClass(OdometerReadingEntity.class);
        verify(odometerLedger).append(any(), reading.capture());
        assertThat(reading.getValue().toView().recordedBy().role()).isEqualTo("ADMIN");
    }

    @Test
    void aZeroStartingOdometerIsRecordedToo() {
        when(ids.newId()).thenReturn(VEHICLE_ID, READING_ID);

        service.createVehicle(new NewVehicle("DK-1", null, "Bajaj RE", 3, 0, null));

        ArgumentCaptor<OdometerReadingEntity> reading = ArgumentCaptor.forClass(OdometerReadingEntity.class);
        verify(odometerLedger).append(any(), reading.capture());
        assertThat(reading.getValue().toView().odometerKm()).isZero();
    }

    @Test
    void aCreatorWithoutAnIdentifiedAccountCreatesNeitherVehicleNorReading() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> service.createVehicle(FleetEntitiesTests.vehicle()))
                .isInstanceOf(AccessDeniedException.class);

        verify(vehicles, never()).saveAndFlush(any());
        verify(odometerLedger, never()).append(any(), any());
    }

    @Test
    void anInvalidVehicleWritesNoReading() {
        when(ids.newId()).thenReturn(VEHICLE_ID, READING_ID);

        assertThatThrownBy(() -> service.createVehicle(new NewVehicle("DK-1", null, "Bajaj RE", 3, -1, null)))
                .isInstanceOf(FleetException.class);

        verify(vehicles, never()).saveAndFlush(any());
        verify(odometerLedger, never()).append(any(), any());
    }

    @Test
    void duplicatePlateIsRefusedBeforeWriting() {
        when(ids.newId()).thenReturn(VEHICLE_ID);
        when(vehicles.existsByPlateNumberIgnoreCase("DK-1234-A")).thenReturn(true);

        assertRefused(() -> service.createVehicle(FleetEntitiesTests.vehicle()),
                FleetErrorCode.VEHICLE_PLATE_ALREADY_EXISTS);
        verify(vehicles, never()).saveAndFlush(any());
        verify(odometerLedger, never()).append(any(), any());
    }

    @Test
    void concurrentDuplicatePlateCaughtByTheDatabaseBecomesTheBusinessError() {
        when(ids.newId()).thenReturn(VEHICLE_ID);
        when(vehicles.saveAndFlush(any())).thenThrow(violation("vehicles_plate_number_uk"));

        assertRefused(() -> service.createVehicle(FleetEntitiesTests.vehicle()),
                FleetErrorCode.VEHICLE_PLATE_ALREADY_EXISTS);
        verify(odometerLedger, never()).append(any(), any());
    }

    @Test
    void unknownVehicleIsNotFound() {
        when(vehicles.findById(VEHICLE_ID)).thenReturn(Optional.empty());
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.empty());

        assertRefused(() -> service.getVehicle(VEHICLE_ID), FleetErrorCode.RESOURCE_NOT_FOUND);
        assertRefused(() -> service.updateVehicle(VEHICLE_ID, VehicleChanges.none().withModel("X")),
                FleetErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void vehicleViewCarriesItsTablet() {
        when(vehicles.findById(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(tablets.findByVehicleId(VEHICLE_ID)).thenReturn(Optional.of(tabletOn(TABLET_ID, VEHICLE_ID)));

        assertThat(service.getVehicle(VEHICLE_ID).tabletId()).isEqualTo(TABLET_ID);
    }

    @Test
    void findVehicleGivesTheSameViewAsGetVehicle() {
        when(vehicles.findById(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(tablets.findByVehicleId(VEHICLE_ID)).thenReturn(Optional.of(tabletOn(TABLET_ID, VEHICLE_ID)));

        assertThat(service.findVehicle(VEHICLE_ID)).hasValueSatisfying(vehicle -> {
            assertThat(vehicle).isEqualTo(service.getVehicle(VEHICLE_ID));
            assertThat(vehicle.tabletId()).isEqualTo(TABLET_ID);
        });
    }

    @Test
    void findVehicleIsEmptyForAnUnknownVehicle() {
        when(vehicles.findById(VEHICLE_ID)).thenReturn(Optional.empty());

        assertThat(service.findVehicle(VEHICLE_ID)).isEmpty();
    }

    @Test
    void emptyVehicleListDoesNotLookUpTablets() {
        when(vehicles.findByStatus(any(), any())).thenReturn(List.of());

        assertThat(service.listVehicles(VehicleStatus.RETIRED)).isEmpty();
        verify(tablets, never()).findByVehicleIdIn(any());
    }

    @Test
    void goingToMaintenanceDuringAShiftIsRefused() {
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(guard.hasOpenShift(VEHICLE_ID)).thenReturn(true);

        assertRefused(() -> service.updateVehicle(VEHICLE_ID, VehicleChanges.none().withStatus(VehicleStatus.MAINTENANCE)),
                FleetErrorCode.VEHICLE_IN_SHIFT);
        verify(vehicles, never()).saveAndFlush(any());
    }

    @Test
    void otherChangesAreAllowedDuringAShift() {
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(tablets.findByVehicleId(VEHICLE_ID)).thenReturn(Optional.empty());
        when(guard.hasOpenShift(VEHICLE_ID)).thenReturn(true);

        Vehicle updated = service.updateVehicle(
                VEHICLE_ID, VehicleChanges.none().withModel("Piaggio Ape").withStatus(VehicleStatus.ACTIVE));

        assertThat(updated.model()).isEqualTo("Piaggio Ape");
        assertThat(updated.status()).isEqualTo(VehicleStatus.ACTIVE);
    }

    @Test
    void newPlateTakenByAnotherVehicleIsRefused() {
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(vehicles.existsByPlateNumberIgnoreCaseAndIdNot("DK-9999-Z", VEHICLE_ID)).thenReturn(true);

        assertRefused(() -> service.updateVehicle(VEHICLE_ID, VehicleChanges.none().withPlateNumber("DK-9999-Z")),
                FleetErrorCode.VEHICLE_PLATE_ALREADY_EXISTS);
    }

    @Test
    void changingOnlyTheCaseOfItsOwnPlateIsAllowed() {
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(tablets.findByVehicleId(VEHICLE_ID)).thenReturn(Optional.empty());

        Vehicle updated = service.updateVehicle(VEHICLE_ID, VehicleChanges.none().withPlateNumber("dk-1234-a"));

        assertThat(updated.plateNumber()).isEqualTo("dk-1234-a");
        verify(vehicles, never()).existsByPlateNumberIgnoreCaseAndIdNot(any(), any());
    }

    // ---------------------------------------------------------------- tablettes

    @Test
    void duplicateImeiIsRefused() {
        when(ids.newId()).thenReturn(TABLET_ID);
        when(tablets.existsByImei("356938035643809")).thenReturn(true);

        assertRefused(() -> service.registerTablet(FleetEntitiesTests.tablet()), FleetErrorCode.TABLET_IMEI_ALREADY_EXISTS);
    }

    @Test
    void concurrentDuplicateImeiCaughtByTheDatabaseBecomesTheBusinessError() {
        when(ids.newId()).thenReturn(TABLET_ID);
        when(tablets.saveAndFlush(any())).thenThrow(violation("tablets_imei_uk"));

        assertRefused(() -> service.registerTablet(FleetEntitiesTests.tablet()), FleetErrorCode.TABLET_IMEI_ALREADY_EXISTS);
    }

    @Test
    void otherIntegrityViolationsAreNotDisguised() {
        DataIntegrityViolationException other = violation("tablets_vehicle_fk");
        when(ids.newId()).thenReturn(TABLET_ID);
        when(tablets.saveAndFlush(any())).thenThrow(other);

        assertThatThrownBy(() -> service.registerTablet(FleetEntitiesTests.tablet())).isSameAs(other);
    }

    // ---------------------------------------------------------------- association

    @Test
    void freeTabletIsAssignedToAVehicleWithoutTablet() {
        TabletEntity tablet = freeTablet(TABLET_ID);
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(tablet));
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(tablets.findByVehicleId(VEHICLE_ID)).thenReturn(Optional.empty());

        Tablet assigned = service.assignTablet(TABLET_ID, VEHICLE_ID);

        assertThat(assigned.vehicleId()).isEqualTo(VEHICLE_ID);
        assertThat(assigned.associatedAt()).isEqualTo(Instant.parse("2026-10-28T09:00:00.123Z"));
        verify(tablets).saveAndFlush(tablet);
        verify(events).publishEvent(new TabletAssociationChanged(TABLET_ID, NOW_MILLIS));
    }

    @Test
    void tabletAssociatedWithAnotherVehicleIsRefused() {
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(tabletOn(TABLET_ID, OTHER_VEHICLE_ID)));
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));

        assertRefused(() -> service.assignTablet(TABLET_ID, VEHICLE_ID), FleetErrorCode.TABLET_ALREADY_ASSOCIATED);
        verify(tablets, never()).saveAndFlush(any());
    }

    @Test
    void vehicleThatAlreadyHasAnotherTabletIsRefused() {
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(freeTablet(TABLET_ID)));
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(tablets.findByVehicleId(VEHICLE_ID)).thenReturn(Optional.of(tabletOn(OTHER_TABLET_ID, VEHICLE_ID)));

        assertRefused(() -> service.assignTablet(TABLET_ID, VEHICLE_ID), FleetErrorCode.TABLET_ALREADY_ASSOCIATED);
        verify(tablets, never()).saveAndFlush(any());
    }

    @Test
    void concurrentSecondTabletCaughtByTheDatabaseBecomesTheBusinessError() {
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(freeTablet(TABLET_ID)));
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(tablets.findByVehicleId(VEHICLE_ID)).thenReturn(Optional.empty());
        when(tablets.saveAndFlush(any())).thenThrow(violation("tablets_vehicle_uk"));

        assertRefused(() -> service.assignTablet(TABLET_ID, VEHICLE_ID), FleetErrorCode.TABLET_ALREADY_ASSOCIATED);
    }

    @Test
    void assigningToTheAlreadyAssociatedVehicleHasNoEffect() {
        TabletEntity tablet = tabletOn(TABLET_ID, VEHICLE_ID);
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(tablet));
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(guard.hasOpenShift(any())).thenReturn(true);

        assertThat(service.assignTablet(TABLET_ID, VEHICLE_ID).vehicleId()).isEqualTo(VEHICLE_ID);
        verify(tablets, never()).saveAndFlush(any());
    }

    @Test
    void assignmentDuringAShiftOnTheTargetVehicleIsRefused() {
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(freeTablet(TABLET_ID)));
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(guard.hasOpenShift(VEHICLE_ID)).thenReturn(true);

        assertRefused(() -> service.assignTablet(TABLET_ID, VEHICLE_ID), FleetErrorCode.VEHICLE_IN_SHIFT);
    }

    @Test
    void assignmentDuringAShiftOnThePreviousVehicleIsRefused() {
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(tabletOn(TABLET_ID, OTHER_VEHICLE_ID)));
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(guard.hasOpenShift(OTHER_VEHICLE_ID)).thenReturn(true);

        assertRefused(() -> service.assignTablet(TABLET_ID, VEHICLE_ID), FleetErrorCode.VEHICLE_IN_SHIFT);
    }

    @Test
    void assignmentToUnknownTabletOrVehicleIsNotFound() {
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.empty());
        assertRefused(() -> service.assignTablet(TABLET_ID, VEHICLE_ID), FleetErrorCode.RESOURCE_NOT_FOUND);

        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(freeTablet(TABLET_ID)));
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.empty());
        assertRefused(() -> service.assignTablet(TABLET_ID, VEHICLE_ID), FleetErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void unassignmentFreesTheTablet() {
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(tabletOn(TABLET_ID, VEHICLE_ID)));
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));

        Tablet freed = service.unassignTablet(TABLET_ID);

        assertThat(freed.vehicleId()).isNull();
        assertThat(freed.associatedAt()).isNull();
        verify(events).publishEvent(new TabletAssociationChanged(TABLET_ID, NOW_MILLIS));
    }

    @Test
    void unassignmentDuringAShiftIsRefused() {
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(tabletOn(TABLET_ID, VEHICLE_ID)));
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));
        when(guard.hasOpenShift(VEHICLE_ID)).thenReturn(true);

        assertRefused(() -> service.unassignTablet(TABLET_ID), FleetErrorCode.VEHICLE_IN_SHIFT);
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void unassigningAFreeTabletHasNoEffect() {
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(freeTablet(TABLET_ID)));

        assertThat(service.unassignTablet(TABLET_ID).vehicleId()).isNull();
        verify(tablets, never()).saveAndFlush(any());
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void withoutShiftGuardNoVehicleIsInShift() {
        when(guards.orderedStream()).thenAnswer(invocation -> Stream.empty());
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(tabletOn(TABLET_ID, VEHICLE_ID)));
        when(vehicles.findByIdForUpdate(VEHICLE_ID)).thenReturn(Optional.of(existingVehicle()));

        assertThat(service.unassignTablet(TABLET_ID).vehicleId()).isNull();
    }

    // ---------------------------------------------------------------- pagination

    @Test
    void firstVehiclePageStartsBeforeEveryPlateAndAsksOneMoreThanTheLimit() {
        when(vehicles.findPageAfter(eq(FleetCursor.FIRST_PLATE), eq(FleetCursor.MIN_ID), any()))
                .thenReturn(List.of(vehicleWithPlate(VEHICLE_ID, "ZG-001")));

        FleetPage<Vehicle> page = service.listVehicles(null, null, 2);

        assertThat(page.items()).extracting(Vehicle::plateNumber).containsExactly("ZG-001");
        assertThat(page.nextCursor()).isNull();
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(vehicles).findPageAfter(eq(FleetCursor.FIRST_PLATE), eq(FleetCursor.MIN_ID), pageable.capture());
        assertThat(pageable.getValue().getPageSize()).isEqualTo(3);
        assertThat(pageable.getValue().getOffset()).isZero();
    }

    @Test
    void fullVehiclePageGivesTheCursorOfItsLastItem() {
        when(vehicles.findPageByStatusAfter(eq(VehicleStatus.ACTIVE), any(), any(), any()))
                .thenReturn(List.of(
                        vehicleWithPlate(VEHICLE_ID, "ZG-001"),
                        vehicleWithPlate(OTHER_VEHICLE_ID, "ZG-002"),
                        vehicleWithPlate(UUID.randomUUID(), "ZG-003")));
        when(tablets.findByVehicleIdIn(any())).thenReturn(List.of(tabletOn(TABLET_ID, VEHICLE_ID)));

        FleetPage<Vehicle> page = service.listVehicles(VehicleStatus.ACTIVE, null, 2);

        assertThat(page.items()).extracting(Vehicle::plateNumber).containsExactly("ZG-001", "ZG-002");
        assertThat(page.items()).extracting(Vehicle::tabletId).containsExactly(TABLET_ID, null);
        assertThat(FleetCursor.readVehicle(page.nextCursor()))
                .isEqualTo(new FleetCursor.VehicleKey("ZG-002", OTHER_VEHICLE_ID));
    }

    @Test
    void nextVehiclePageStartsAfterTheCursorKey() {
        String cursor = FleetCursor.vehicle("ZG-002", OTHER_VEHICLE_ID);
        when(vehicles.findPageAfter(eq("ZG-002"), eq(OTHER_VEHICLE_ID), any())).thenReturn(List.of());

        FleetPage<Vehicle> page = service.listVehicles(null, cursor, null);

        assertThat(page.items()).isEmpty();
        assertThat(page.nextCursor()).isNull();
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(vehicles).findPageAfter(eq("ZG-002"), eq(OTHER_VEHICLE_ID), pageable.capture());
        assertThat(pageable.getValue().getPageSize()).isEqualTo(21);
    }

    @Test
    void tabletPagesFollowTheAssociationFilterAndTheCursorKey() {
        Instant createdAt = Instant.parse("2026-10-28T08:00:00Z");
        String cursor = FleetCursor.tablet(createdAt, OTHER_TABLET_ID);
        when(tablets.findPageBefore(eq(FleetCursor.LAST_INSTANT), eq(FleetCursor.MAX_ID), any()))
                .thenReturn(List.of(freeTablet(TABLET_ID), freeTablet(OTHER_TABLET_ID)));
        when(tablets.findAssociatedPageBefore(eq(createdAt), eq(OTHER_TABLET_ID), any())).thenReturn(List.of());
        when(tablets.findFreePageBefore(any(), any(), any())).thenReturn(List.of(freeTablet(TABLET_ID)));

        FleetPage<Tablet> all = service.listTablets(null, null, 1);
        assertThat(all.items()).extracting(Tablet::id).containsExactly(TABLET_ID);
        assertThat(FleetCursor.readTablet(all.nextCursor())).isEqualTo(new FleetCursor.TabletKey(NOW, TABLET_ID));

        assertThat(service.listTablets(true, cursor, 5).items()).isEmpty();
        assertThat(service.listTablets(false, null, 5).items()).extracting(Tablet::id).containsExactly(TABLET_ID);
    }

    @Test
    void invalidCursorOrLimitIsRefusedBeforeReading() {
        assertThatThrownBy(() -> service.listVehicles(null, "pas un curseur !", 2))
                .isInstanceOfSatisfying(FleetException.class, e -> assertThat(e.field()).isEqualTo("cursor"));
        assertThatThrownBy(() -> service.listTablets(null, null, 0))
                .isInstanceOfSatisfying(FleetException.class, e -> assertThat(e.field()).isEqualTo("limit"));
        verify(vehicles, never()).findPageAfter(any(), any(), any());
        verify(tablets, never()).findPageBefore(any(), any(), any());
    }

    // ---------------------------------------------------------------- révocation (ADR 0040 point 9, ADR 0041)

    @Test
    void revocationSetsTheCoreTimeAndKeepsTheAssociationAndTheShift() {
        TabletEntity tablet = tabletOn(TABLET_ID, VEHICLE_ID);
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(tablet));
        when(guard.hasOpenShift(any())).thenReturn(true);

        Tablet revoked = service.revokeTablet(TABLET_ID);

        assertThat(revoked.revokedAt()).isEqualTo(NOW_MILLIS);
        assertThat(revoked.vehicleId()).isEqualTo(VEHICLE_ID);
        assertThat(revoked.associatedAt()).isEqualTo(NOW);
        assertThat(revoked.model()).isEqualTo(FleetEntitiesTests.tablet().model());
        verify(tablets).saveAndFlush(tablet);
        verify(events).publishEvent(new TabletRevoked(TABLET_ID, NOW_MILLIS));
        // Service ouvert : la révocation n'en dépend pas et ne le touche pas (ADR 0041, point 3).
        verify(guard, never()).hasOpenShift(any());
    }

    @Test
    void revokingARevokedTabletKeepsTheFirstDateAndWritesNothing() {
        TabletEntity tablet = freeTablet(TABLET_ID);
        Instant first = Instant.parse("2026-11-01T07:00:00Z");
        tablet.revoke(first);
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(tablet));

        assertThat(service.revokeTablet(TABLET_ID).revokedAt()).isEqualTo(first);
        verify(tablets, never()).saveAndFlush(any());
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void revokingAnUnknownTabletIsNotFound() {
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.empty());

        assertRefused(() -> service.revokeTablet(TABLET_ID), FleetErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void aRevokedTabletCannotBeAssociatedWhateverTheVehicle() {
        TabletEntity free = freeTablet(TABLET_ID);
        free.revoke(NOW);
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(free));
        when(vehicles.findByIdForUpdate(any())).thenReturn(Optional.of(existingVehicle()));

        assertRefused(() -> service.assignTablet(TABLET_ID, VEHICLE_ID), FleetErrorCode.TABLET_REVOKED_NOT_ASSIGNABLE);
        verify(tablets, never()).saveAndFlush(any());
    }

    @Test
    void theRevocationIsCheckedBeforeTheOtherAssignmentRules() {
        TabletEntity associated = tabletOn(TABLET_ID, VEHICLE_ID);
        associated.revoke(NOW);
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(associated));
        when(vehicles.findByIdForUpdate(any())).thenReturn(Optional.of(existingVehicle()));
        when(guard.hasOpenShift(any())).thenReturn(true);

        // Même véhicule (sinon sans effet), autre véhicule (sinon TABLET_ALREADY_ASSOCIATED), service ouvert.
        assertRefused(() -> service.assignTablet(TABLET_ID, VEHICLE_ID), FleetErrorCode.TABLET_REVOKED_NOT_ASSIGNABLE);
        assertRefused(
                () -> service.assignTablet(TABLET_ID, OTHER_VEHICLE_ID), FleetErrorCode.TABLET_REVOKED_NOT_ASSIGNABLE);
        verify(tablets, never()).saveAndFlush(any());
    }

    @Test
    void aRevokedTabletIsRefusedEvenForAnUnknownVehicle() {
        TabletEntity tablet = freeTablet(TABLET_ID);
        tablet.revoke(NOW);
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(tablet));
        when(vehicles.findByIdForUpdate(any())).thenReturn(Optional.empty());

        // 409 avant le 404 : le véhicule demandé n'est même pas lu.
        assertRefused(() -> service.assignTablet(TABLET_ID, VEHICLE_ID), FleetErrorCode.TABLET_REVOKED_NOT_ASSIGNABLE);
        verify(vehicles, never()).findByIdForUpdate(any());
        verify(tablets, never()).saveAndFlush(any());
    }

    @Test
    void aRevokedTabletCanStillBeUnassigned() {
        TabletEntity tablet = tabletOn(TABLET_ID, VEHICLE_ID);
        tablet.revoke(NOW);
        when(tablets.findByIdForUpdate(TABLET_ID)).thenReturn(Optional.of(tablet));

        Tablet unassigned = service.unassignTablet(TABLET_ID);

        assertThat(unassigned.vehicleId()).isNull();
        assertThat(unassigned.revokedAt()).isEqualTo(NOW);
        verify(tablets).saveAndFlush(tablet);
    }

    // ---------------------------------------------------------------- outils

    private static VehicleEntity vehicleWithPlate(UUID id, String plate) {
        VehicleEntity vehicle =
                VehicleEntity.create(id, new NewVehicle(plate, null, "Bajaj RE", 3, 0, null), NOW_MILLIS);
        vehicle.markPersisted();
        return vehicle;
    }

    private static VehicleEntity existingVehicle() {
        VehicleEntity vehicle = VehicleEntity.create(VEHICLE_ID, FleetEntitiesTests.vehicle(), NOW);
        vehicle.markPersisted();
        return vehicle;
    }

    private static TabletEntity freeTablet(UUID id) {
        TabletEntity tablet = TabletEntity.create(id, FleetEntitiesTests.tablet(), NOW);
        tablet.markPersisted();
        return tablet;
    }

    private static TabletEntity tabletOn(UUID id, UUID vehicleId) {
        TabletEntity tablet = freeTablet(id);
        tablet.assignTo(vehicleId, NOW);
        return tablet;
    }

    private static DataIntegrityViolationException violation(String constraint) {
        return new DataIntegrityViolationException(
                "violation", new ConstraintViolationException("violation", new SQLException("23505"), constraint));
    }

    private static void assertRefused(ThrowingCallable action, FleetErrorCode code) {
        assertThatThrownBy(action)
                .isInstanceOfSatisfying(FleetException.class, e -> assertThat(e.code()).isEqualTo(code));
    }
}
