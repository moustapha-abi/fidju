package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import sn.fidju.account.Role;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.ride.RideStatus;
import sn.fidju.shared.GeoPoint;
import sn.fidju.tracking.AlertRegistry;
import sn.fidju.tracking.AlertRegistry.OpenedSafetyAlert;
import sn.fidju.tracking.AlertRegistry.SafetyAlertOpening;

/**
 * {@code triggerSafetyAlert} sans base (L1-SAF-01, partie 1) : course lue par l'API publique du module Courses, alerte
 * créée par celle du module Suivi (doublures de test). Déclenchement par le chauffeur attribué et par le passager dans
 * chacun des trois états actifs, {@code 409 RIDE_NOT_ACTIVE} dans tous les autres, {@code 404} pour les autres personnes,
 * journaux sans donnée personnelle. Identifiants et coordonnées fictifs.
 */
@ExtendWith(OutputCaptureExtension.class)
class SafetyAlertServiceTests {

    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-00000000b001");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000b002");
    private static final UUID PASSENGER = UUID.fromString("0190d0a0-0000-7000-8000-00000000b003");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-00000000b004");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-00000000b005");
    private static final UUID STRANGER = UUID.fromString("0190d0a0-0000-7000-8000-00000000b006");
    private static final UUID ALERT = UUID.fromString("0190d0a0-0000-7000-8000-00000000b007");
    private static final UUID PHONE_ID = UUID.fromString("0190d0a0-0000-7000-8000-00000000b008");
    private static final Instant CREATED_AT = Instant.parse("2026-11-27T10:00:00.123Z");
    private static final GeoPoint POINT = new GeoPoint(0.4848484, 0.5959595);

    private static final ObjectMapper JSON = new ObjectMapper();

    private final RideQueries rides = mock(RideQueries.class);
    private final AlertRegistry registry = mock(AlertRegistry.class);
    private final SafetySettingsStore settings = mock(SafetySettingsStore.class);
    private final SafetyEscalationDeadlines deadlines = mock(SafetyEscalationDeadlines.class);
    private final SafetyAlertService service = new SafetyAlertService(rides, registry, settings, deadlines);

    // ---------------------------------------------------------------- déclenchement

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void theAssignedDriverRaisesTheAlertInEachActiveState(RideStatus status) {
        ride(status);

        JsonNode alert = service.trigger(driver(), order(POINT));

        SafetyAlertOpening opening = opened();
        assertThat(opening.rideId()).isEqualTo(RIDE);
        assertThat(opening.vehicleId()).isEqualTo(VEHICLE);
        assertThat(opening.driverId()).isEqualTo(DRIVER);
        assertThat(opening.shiftId()).isEqualTo(SHIFT);
        assertThat(opening.passengerId()).isEqualTo(PASSENGER);
        assertThat(opening.raisedById()).isEqualTo(DRIVER);
        assertThat(opening.raisedByRole()).isEqualTo(Role.DRIVER);
        assertThat(opening.position()).isEqualTo(POINT);
        assertThat(alert.get("type").asText()).isEqualTo("SAFETY");
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void aDriverCumulatingABackOfficeRoleGetsTheAlertWithoutThePassengerAccount(Role backOffice) {
        when(rides.findParties(RIDE))
                .thenReturn(Optional.of(new RideParties(RIDE, RideStatus.EN_COURSE, PASSENGER, DRIVER, VEHICLE, SHIFT)));
        ObjectNode stored = JSON.createObjectNode().put("type", "SAFETY");
        stored.putObject("passenger").put("id", PASSENGER.toString());
        when(registry.openSafetyAlert(any(SafetyAlertOpening.class)))
                .thenReturn(new OpenedSafetyAlert(ALERT, CREATED_AT, stored));

        SafetyCaller cumulated = new SafetyCaller(DRIVER, Set.of(Role.DRIVER, backOffice), VEHICLE);

        JsonNode alert = service.trigger(cumulated, order(POINT));

        assertThat(alert.path("passenger").has("id")).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void thePassengerOfTheRideRaisesTheAlertInEachActiveState(RideStatus status) {
        ride(status);

        service.trigger(passenger(), order(POINT));

        SafetyAlertOpening opening = opened();
        assertThat(opening.raisedById()).isEqualTo(PASSENGER);
        assertThat(opening.raisedByRole()).isEqualTo(Role.PASSENGER);
        assertThat(opening.passengerId()).isEqualTo(PASSENGER);
        assertThat(opening.driverId()).isEqualTo(DRIVER);
        assertThat(opening.vehicleId()).isEqualTo(VEHICLE);
        assertThat(opening.position()).isEqualTo(POINT);
    }

    @Test
    void theAlertIsRaisedWithoutPositionWhenTheDeviceSendsNone() {
        ride(RideStatus.EN_COURSE);

        service.trigger(passenger(), order(null));

        assertThat(opened().position()).isNull();
    }

    /** Course sans compte passager (hélée) : seul le chauffeur la déclenche, et l'alerte ne porte aucun passager. */
    @Test
    void aRideWithoutPassengerAccountIsRaisedByItsDriverWithoutPassenger() {
        when(rides.findParties(RIDE))
                .thenReturn(Optional.of(new RideParties(RIDE, RideStatus.EN_COURSE, null, DRIVER, VEHICLE, SHIFT)));
        when(registry.openSafetyAlert(any(SafetyAlertOpening.class)))
                .thenReturn(new OpenedSafetyAlert(ALERT, CREATED_AT, JSON.createObjectNode().put("type", "SAFETY")));

        service.trigger(driver(), order(null));

        assertThat(opened().passengerId()).isNull();
        assertThat(opened().raisedByRole()).isEqualTo(Role.DRIVER);
    }

    // ---------------------------------------------------------------- course non active

    @ParameterizedTest
    @EnumSource(
            value = RideStatus.class,
            names = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "TERMINEE", "PAYEE", "ANNULEE"})
    void aRideOutsideTheThreeActiveStatesIsRefusedWithRideNotActive(RideStatus status) {
        when(rides.findParties(RIDE))
                .thenReturn(Optional.of(new RideParties(RIDE, status, PASSENGER, DRIVER, VEHICLE, SHIFT)));

        for (SafetyCaller caller : new SafetyCaller[] {driver(), passenger()}) {
            assertThatThrownBy(() -> service.trigger(caller, order(POINT)))
                    .as("%s en %s", caller.roles(), status)
                    .isInstanceOfSatisfying(SafetyException.class, e -> {
                        assertThat(e.code()).isEqualTo(SafetyErrorCode.RIDE_NOT_ACTIVE);
                        assertThat(e.code().httpStatus()).isEqualTo(409);
                    });
        }
        verifyNoInteractions(registry);
    }

    @Test
    void everyStatusIsEitherActiveOrRefused() {
        // Garde-fou : un statut ajouté un jour doit être classé ici.
        Set<RideStatus> active = EnumSet.of(RideStatus.ACCEPTEE, RideStatus.SUR_PLACE, RideStatus.EN_COURSE);
        for (RideStatus status : RideStatus.values()) {
            assertThat(status.isActive()).as(status.name()).isEqualTo(active.contains(status));
        }
    }

    // ---------------------------------------------------------------- course inconnue ou d'autrui

    @Test
    void anUnknownRideIsNotFound() {
        when(rides.findParties(RIDE)).thenReturn(Optional.empty());

        assertNotFound(driver());
        assertNotFound(passenger());
    }

    @Test
    void anotherDriverAndAnotherPassengerGetTheSameAnswerAsAnUnknownRide() {
        ride(RideStatus.EN_COURSE);

        assertNotFound(new SafetyCaller(STRANGER, Set.of(Role.DRIVER), VEHICLE));
        assertNotFound(new SafetyCaller(STRANGER, Set.of(Role.PASSENGER), null));
        // Le chauffeur attribué, mais depuis la tablette d'un autre véhicule : course inconnue pour lui.
        assertNotFound(new SafetyCaller(DRIVER, Set.of(Role.DRIVER), UUID.randomUUID()));
    }

    /** Le refus d'appartenance passe avant celui de l'état : une course d'autrui ne révèle pas qu'elle est close. */
    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"TERMINEE", "ANNULEE"})
    void aClosedRideOfSomeoneElseIsNotFoundNotNotActive(RideStatus status) {
        when(rides.findParties(RIDE))
                .thenReturn(Optional.of(new RideParties(RIDE, status, PASSENGER, DRIVER, VEHICLE, SHIFT)));

        assertNotFound(new SafetyCaller(STRANGER, Set.of(Role.PASSENGER), null));
        assertNotFound(new SafetyCaller(STRANGER, Set.of(Role.DRIVER), VEHICLE));
    }

    @Test
    void theSameMessageAnswersAnUnknownRideAndARideOfSomeoneElse() {
        ride(RideStatus.EN_COURSE);
        String ofSomeoneElse = messageOfRefusal(new SafetyCaller(STRANGER, Set.of(Role.PASSENGER), null));
        when(rides.findParties(RIDE)).thenReturn(Optional.empty());

        assertThat(messageOfRefusal(passenger())).isEqualTo(ofSomeoneElse);
    }

    // ---------------------------------------------------------------- échéance d'escalade (partie 2b-2a)

    @Test
    void theDeadlineIsTheCreationTimeOfTheAlertPlusTheTimeoutInForce() {
        ride(RideStatus.EN_COURSE);
        when(settings.findAcknowledgementTimeout()).thenReturn(Optional.of(90));

        service.trigger(driver(), order(POINT));

        verify(deadlines).record(ALERT, CREATED_AT.plusSeconds(90));
    }

    @Test
    void withoutSettingsNoDeadlineIsWrittenAndTheAlertIsStillReturned() {
        ride(RideStatus.EN_COURSE);
        when(settings.findAcknowledgementTimeout()).thenReturn(Optional.empty());

        JsonNode alert = service.trigger(driver(), order(POINT));

        verifyNoInteractions(deadlines);
        assertThat(alert.get("type").asText()).isEqualTo("SAFETY");
        assertThat(opened().rideId()).isEqualTo(RIDE);
    }

    /** La réponse est celle du registre, telle quelle, avec ou sans paramètres. */
    @Test
    void theAnswerIsTheRegistryViewWhateverTheSettings() {
        ride(RideStatus.EN_COURSE);
        when(settings.findAcknowledgementTimeout()).thenReturn(Optional.empty());
        JsonNode without = service.trigger(driver(), order(POINT));
        when(settings.findAcknowledgementTimeout()).thenReturn(Optional.of(45));

        JsonNode with = service.trigger(driver(), order(POINT));

        assertThat(with).isEqualTo(without).isEqualTo(JSON.createObjectNode().put("type", "SAFETY"));
    }

    @Test
    void theTimeoutInForceAtCreationIsUsedEachTime() {
        ride(RideStatus.EN_COURSE);
        when(settings.findAcknowledgementTimeout()).thenReturn(Optional.of(90), Optional.of(600));

        service.trigger(driver(), order(POINT));
        service.trigger(driver(), order(POINT));

        verify(deadlines).record(ALERT, CREATED_AT.plusSeconds(90));
        verify(deadlines).record(ALERT, CREATED_AT.plusSeconds(600));
    }

    /** Le déclenchement ne lit que le délai : les numéros ne sont jamais chargés. */
    @Test
    void theTriggerNeverLoadsThePhoneNumbers() {
        ride(RideStatus.EN_COURSE);
        when(settings.findAcknowledgementTimeout()).thenReturn(Optional.of(90));

        service.trigger(driver(), order(POINT));

        verify(settings, never()).find();
    }

    /**
     * Le délai est lu sous le verrou partagé des paramètres, avant la création de l'alerte : une saisie concurrente ne
     * peut pas s'intercaler entre la lecture et l'heure de création (revue de la PR #436).
     */
    @Test
    void theTimeoutIsReadUnderTheSharedLockBeforeTheAlertIsCreated() {
        ride(RideStatus.EN_COURSE);
        when(settings.findAcknowledgementTimeout()).thenReturn(Optional.of(90));

        service.trigger(driver(), order(POINT));

        InOrder sequence = inOrder(settings, registry, deadlines);
        sequence.verify(settings).lockShared();
        sequence.verify(settings).findAcknowledgementTimeout();
        sequence.verify(registry).openSafetyAlert(any(SafetyAlertOpening.class));
        sequence.verify(deadlines).record(ALERT, CREATED_AT.plusSeconds(90));
        verify(settings, never()).lock();
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = {"DEMANDEE", "TERMINEE", "ANNULEE"})
    void aRefusedTriggerReadsNoSettingsAndWritesNoDeadline(RideStatus status) {
        when(rides.findParties(RIDE))
                .thenReturn(Optional.of(new RideParties(RIDE, status, PASSENGER, DRIVER, VEHICLE, SHIFT)));

        assertThatThrownBy(() -> service.trigger(driver(), order(POINT))).isInstanceOf(SafetyException.class);

        verifyNoInteractions(settings, deadlines);
    }

    // ---------------------------------------------------------------- alerte de sécurité gardée (ADR 0093)

    @Test
    void theDriversAlertClosesTheHeldOneAfterItIsOpened() {
        ride(RideStatus.EN_COURSE);

        service.trigger(driverOnPhone(), order(POINT));

        InOrder order = inOrder(registry);
        order.verify(registry).openSafetyAlert(any());
        order.verify(registry).closeHeldSafetyAlert(PHONE_ID, DRIVER, ALERT);
    }

    @Test
    void thePassengersAlertClosesNothing() {
        ride(RideStatus.EN_COURSE);

        service.trigger(passenger(), order(POINT));
        service.replayed(driverOnPhone(), stored(Role.PASSENGER));

        verify(registry, never()).closeHeldSafetyAlert(any(), any(), any());
    }

    @Test
    void theReplayOfTheDriversAlertClosesTheHeldOneWithoutRaisingAnother() {
        service.replayed(driverOnPhone(), stored(Role.DRIVER));

        verify(registry).closeHeldSafetyAlert(PHONE_ID, DRIVER, ALERT);
        verify(registry, never()).openSafetyAlert(any());
    }

    private static SafetyCaller driverOnPhone() {
        return new SafetyCaller(DRIVER, Set.of(Role.DRIVER), VEHICLE, PHONE_ID);
    }

    private static JsonNode stored(Role raisedBy) {
        ObjectNode alert = JSON.createObjectNode().put("id", ALERT.toString());
        alert.putObject("raisedBy").put("role", raisedBy.name());
        return alert;
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void theLogsCarryIdentifiersOnlyNeverPositionNameNorNumber(CapturedOutput output) throws Exception {
        ride(RideStatus.EN_COURSE);
        when(settings.findAcknowledgementTimeout()).thenReturn(Optional.of(90));

        service.trigger(driver(), order(POINT));

        assertThat(output.getAll()).doesNotContain("+221770000001", "770000001");
        assertThat(output.getAll()).contains(ALERT.toString(), RIDE.toString(), DRIVER.toString(), "DRIVER");
        assertThat(output.getAll()).doesNotContain("4848484", "5959595", "+221");
    }

    // ---------------------------------------------------------------- outils

    private void ride(RideStatus status) {
        when(rides.findParties(RIDE))
                .thenReturn(Optional.of(new RideParties(RIDE, status, PASSENGER, DRIVER, VEHICLE, SHIFT)));
        when(registry.openSafetyAlert(any(SafetyAlertOpening.class)))
                .thenReturn(new OpenedSafetyAlert(ALERT, CREATED_AT, JSON.createObjectNode().put("type", "SAFETY")));
    }

    private SafetyAlertOpening opened() {
        ArgumentCaptor<SafetyAlertOpening> captor = ArgumentCaptor.forClass(SafetyAlertOpening.class);
        verify(registry).openSafetyAlert(captor.capture());
        return captor.getValue();
    }

    private void assertNotFound(SafetyCaller caller) {
        assertThatThrownBy(() -> service.trigger(caller, order(POINT)))
                .isInstanceOfSatisfying(SafetyException.class, e -> {
                    assertThat(e.code()).isEqualTo(SafetyErrorCode.RESOURCE_NOT_FOUND);
                    assertThat(e.code().httpStatus()).isEqualTo(404);
                });
        verify(registry, never()).openSafetyAlert(any());
    }

    private String messageOfRefusal(SafetyCaller caller) {
        try {
            service.trigger(caller, order(POINT));
        } catch (SafetyException e) {
            return e.code() + ":" + e.getMessage();
        }
        throw new AssertionError("Refus attendu.");
    }

    private static SafetyCaller driver() {
        return new SafetyCaller(DRIVER, Set.of(Role.DRIVER), VEHICLE);
    }

    private static SafetyCaller passenger() {
        return new SafetyCaller(PASSENGER, Set.of(Role.PASSENGER), null);
    }

    private static SafetyAlertOrder order(GeoPoint position) {
        return new SafetyAlertOrder(RIDE, position, null);
    }
}
