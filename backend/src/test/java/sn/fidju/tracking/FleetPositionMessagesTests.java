package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import sn.fidju.driver.DriverAvailability;
import sn.fidju.driver.VehicleDuty;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.RealtimePublisher;
import sn.fidju.tracking.FleetPositionMessages.VehiclePositionData;
import sn.fidju.tracking.PositionRepository.LatestPosition;
import sn.fidju.tracking.PositionRepository.NewPosition;
import sn.fidju.tracking.VehicleLiveStatus.LiveAvailability;

/**
 * {@code VEHICLE_POSITION} ({@code docs/api/websocket.md}, section 3.1), sans base : règle du point diffusé (plus récent
 * du lot, en service, plus récent que la dernière position connue) et contenu du message (même vue que
 * {@code listLatestVehiclePositions}). Coordonnées fictives.
 */
class FleetPositionMessagesTests {

    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000002a01");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-000000002b01");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-000000002c01");
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-000000002d01");
    private static final Instant T0 = Instant.parse("2026-11-08T09:00:00Z");

    private final RealtimePublisher publisher = mock(RealtimePublisher.class);
    private final FleetService fleet = mock(FleetService.class);
    private final DriverAvailability duties = mock(DriverAvailability.class);
    private final FleetPositionMessages messages = new FleetPositionMessages(publisher, fleet, duties);

    // ---------------------------------------------------------------- point diffusé

    @Test
    void theNewestPointOfTheBatchIsPublishedWhenTheVehicleHadNoPosition() {
        LatestPosition after = position(T0.plusSeconds(10));

        assertThat(FleetPositionMessages.livePosition(null, after, T0.plusSeconds(10))).isSameAs(after);
    }

    @Test
    void theNewestPointOfTheBatchIsPublishedWhenItIsNewerThanTheLastKnownPosition() {
        LatestPosition after = position(T0.plusSeconds(10));

        assertThat(FleetPositionMessages.livePosition(position(T0), after, T0.plusSeconds(10))).isSameAs(after);
    }

    /** Points anciens renvoyés après une coupure : stockés, la dernière position connue reste la plus récente. */
    @Test
    void aBatchOlderThanTheLastKnownPositionIsNotPublished() {
        LatestPosition known = position(T0);

        assertThat(FleetPositionMessages.livePosition(known, known, T0.minusSeconds(30))).isNull();
    }

    /** Point le plus récent du lot déjà reçu (doublon) : la dernière position connue ne change pas. */
    @Test
    void aBatchWhoseNewestPointIsAlreadyKnownIsNotPublished() {
        LatestPosition known = position(T0);

        assertThat(FleetPositionMessages.livePosition(known, position(T0), T0)).isNull();
    }

    /** Position plus récente apportée entre-temps par un autre lot : ce n'est pas un point de ce lot. */
    @Test
    void aNewerPositionFromAnotherBatchIsNotPublishedForThisBatch() {
        assertThat(FleetPositionMessages.livePosition(position(T0), position(T0.plusSeconds(20)), T0.plusSeconds(10)))
                .isNull();
    }

    /** Lot sans point en service (ADR 0011) : rien n'est diffusé, même si le véhicule a une position en service. */
    @Test
    void aBatchWithoutAnOnDutyPointIsNotPublished() {
        assertThat(FleetPositionMessages.livePosition(null, position(T0), null)).isNull();
        assertThat(FleetPositionMessages.livePosition(null, null, null)).isNull();
    }

    @Test
    void theNewestOnDutyPointIgnoresOffDutyPointsAndTheOrderOfTheBatch() {
        List<NewPosition> batch = List.of(
                newPosition(T0.plusSeconds(5), SHIFT),
                // Hors service, plus récent : jamais retenu (ADR 0011).
                newPosition(T0.plusSeconds(60), null),
                newPosition(T0.plusSeconds(20), SHIFT),
                newPosition(T0, SHIFT));

        assertThat(PositionService.newestOnDuty(batch)).isEqualTo(T0.plusSeconds(20));
    }

    @Test
    void aBatchOfOffDutyPointsHasNoNewestOnDutyPoint() {
        assertThat(PositionService.newestOnDuty(List.of(newPosition(T0, null)))).isNull();
        assertThat(PositionService.newestOnDuty(List.of())).isNull();
    }

    // ---------------------------------------------------------------- contenu du message

    @Test
    void theMessageCarriesTheLiveViewOfAVehicleOnARide() {
        when(fleet.getVehicle(VEHICLE)).thenReturn(vehicle(VehicleStatus.ACTIVE, "2"));
        when(duties.dutyOfVehicles(List.of(VEHICLE)))
                .thenReturn(Map.of(VEHICLE, new VehicleDuty(VEHICLE, SHIFT, DRIVER, RIDE)));
        LatestPosition position = position(T0);

        messages.vehiclePosition(VEHICLE, position);

        VehiclePositionData data = published();
        assertThat(data.vehicleId()).isEqualTo(VEHICLE);
        assertThat(data.fleetNumber()).isEqualTo("2");
        assertThat(data.driverId()).isEqualTo(DRIVER);
        assertThat(data.shiftId()).isEqualTo(SHIFT);
        assertThat(data.availability()).isEqualTo(LiveAvailability.ON_RIDE);
        assertThat(data.currentRideId()).isEqualTo(RIDE);
        assertThat(data.position().recordedAt()).isEqualTo(T0);
        assertThat(data.position().point()).isEqualTo(new GeoPoint(12.5681, -16.2733));
        assertThat(data.position().source()).isEqualTo(PositionSource.TABLET);
        assertThat(data.position().speedMetersPerSecond()).isEqualTo(6.4);
        assertThat(data.position().headingDegrees()).isEqualTo(182.0);
        assertThat(data.position().accuracyMeters()).isEqualTo(8.0);
        assertThat(data.receivedAt()).isEqualTo(T0.plusSeconds(2));
    }

    @Test
    void aVehicleOnShiftWithoutARideIsAvailable() {
        when(fleet.getVehicle(VEHICLE)).thenReturn(vehicle(VehicleStatus.ACTIVE, null));
        when(duties.dutyOfVehicles(List.of(VEHICLE)))
                .thenReturn(Map.of(VEHICLE, new VehicleDuty(VEHICLE, SHIFT, DRIVER, null)));

        messages.vehiclePosition(VEHICLE, position(T0));

        VehiclePositionData data = published();
        assertThat(data.availability()).isEqualTo(LiveAvailability.AVAILABLE);
        assertThat(data.currentRideId()).isNull();
        assertThat(data.fleetNumber()).isNull();
    }

    /**
     * Point d'un service fermé renvoyé après une coupure, plus récent que la position connue : il est en service et
     * diffusé, mais le véhicule n'a plus de service ouvert ({@code OFF_DUTY}, sans chauffeur ni service), comme dans
     * {@code listLatestVehiclePositions}.
     */
    @Test
    void aVehicleWithoutAnOpenShiftIsOffDutyWithoutDriverNorShift() {
        when(fleet.getVehicle(VEHICLE)).thenReturn(vehicle(VehicleStatus.MAINTENANCE, "3"));
        when(duties.dutyOfVehicles(List.of(VEHICLE))).thenReturn(Map.of());

        messages.vehiclePosition(VEHICLE, position(T0));

        VehiclePositionData data = published();
        assertThat(data.availability()).isEqualTo(LiveAvailability.OFF_DUTY);
        assertThat(data.driverId()).isNull();
        assertThat(data.shiftId()).isNull();
        assertThat(data.currentRideId()).isNull();
        assertThat(data.position().recordedAt()).isEqualTo(T0);
    }

    /** Véhicule sorti de la flotte : absent de la liste « Flotte en direct », il n'est pas diffusé. */
    @Test
    void aRetiredVehicleIsNotPublished() {
        when(fleet.getVehicle(VEHICLE)).thenReturn(vehicle(VehicleStatus.RETIRED, "9"));

        messages.vehiclePosition(VEHICLE, position(T0));

        verify(publisher, never()).publishAfterCommit(anyString(), anyString(), any());
        verifyNoInteractions(duties);
    }

    @ParameterizedTest
    @EnumSource(value = VehicleStatus.class, names = {"ACTIVE", "MAINTENANCE"})
    void theListedVehiclesArePublished(VehicleStatus status) {
        when(fleet.getVehicle(VEHICLE)).thenReturn(vehicle(status, "1"));
        when(duties.dutyOfVehicles(List.of(VEHICLE))).thenReturn(Map.of());

        messages.vehiclePosition(VEHICLE, position(T0));

        assertThat(published().vehicleId()).isEqualTo(VEHICLE);
    }

    @Test
    void theMessageHidesTheCoordinatesFromLogs() {
        when(fleet.getVehicle(VEHICLE)).thenReturn(vehicle(VehicleStatus.ACTIVE, "2"));
        when(duties.dutyOfVehicles(List.of(VEHICLE)))
                .thenReturn(Map.of(VEHICLE, new VehicleDuty(VEHICLE, SHIFT, DRIVER, RIDE)));

        messages.vehiclePosition(VEHICLE, position(T0));

        String text = published().toString();
        assertThat(text).contains(VEHICLE.toString()).doesNotContain("12.5681").doesNotContain("16.2733")
                .doesNotContain("6.4").doesNotContain("182");
    }

    // ---------------------------------------------------------------- outils

    /** Message publié sur {@code /topic/fleet/positions}, sous le type {@code VEHICLE_POSITION}. */
    private VehiclePositionData published() {
        ArgumentCaptor<Object> data = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishAfterCommit(eq("/topic/fleet/positions"), eq("VEHICLE_POSITION"), data.capture());
        assertThat(data.getValue()).isInstanceOf(VehiclePositionData.class);
        return (VehiclePositionData) data.getValue();
    }

    private static Vehicle vehicle(VehicleStatus status, String fleetNumber) {
        return new Vehicle(VEHICLE, "ZG-FICTIF", fleetNumber, "Modèle fictif", 3, 0, status, null, T0.minusSeconds(86400));
    }

    private static LatestPosition position(Instant recordedAt) {
        return new LatestPosition(
                VEHICLE,
                PositionSource.TABLET,
                recordedAt,
                recordedAt.plusSeconds(2),
                new GeoPoint(12.5681, -16.2733),
                6.4,
                182.0,
                8.0);
    }

    private static NewPosition newPosition(Instant recordedAt, UUID shiftId) {
        return new NewPosition(
                VEHICLE, PositionSource.TABLET, recordedAt, recordedAt, 12.5, -16.2, null, null, null, shiftId);
    }
}
