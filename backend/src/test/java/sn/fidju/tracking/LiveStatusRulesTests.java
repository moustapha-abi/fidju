package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sn.fidju.driver.VehicleDuty;
import sn.fidju.fleet.Vehicle;
import sn.fidju.fleet.VehicleStatus;
import sn.fidju.shared.GeoPoint;
import sn.fidju.tracking.PositionRepository.LatestPosition;
import sn.fidju.tracking.VehicleLiveStatus.DriverView;
import sn.fidju.tracking.VehicleLiveStatus.LiveAvailability;

/**
 * Règle de l'état d'un véhicule dans la vue « Flotte en direct » ({@link LiveStatusService#status}), sans base :
 * disponibilité déduite du service ouvert et de la course, position en service reprise telle quelle, {@code silent}
 * repris de l'alerte « tablette silencieuse » (L1-TRK-02), et {@code toString()} sans nom ni coordonnée.
 */
class LiveStatusRulesTests {

    private static final Instant NOW = Instant.parse("2026-11-05T10:00:00Z");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000002a01");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-000000002b01");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-000000002c01");
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-000000002d01");

    private static final Vehicle VEHICLE_VIEW =
            new Vehicle(VEHICLE, "ZG-RULE-1", "T9", "Modèle fictif", 3, 1000, VehicleStatus.ACTIVE, null, NOW);
    private static final DriverView AWA = new DriverView(DRIVER, "Awa", "Diop");
    private static final LatestPosition POSITION = new LatestPosition(
            VEHICLE,
            PositionSource.TABLET,
            NOW.minusSeconds(30),
            NOW.minusSeconds(28),
            new GeoPoint(12.5678901, -16.2345678),
            4.5,
            90.0,
            8.0);

    @Test
    void withoutOpenShiftTheVehicleIsOffDutyWithoutDriverShiftNorRide() {
        VehicleLiveStatus status = LiveStatusService.status(VEHICLE_VIEW, null, AWA, POSITION, false);

        assertThat(status.availability()).isEqualTo(LiveAvailability.OFF_DUTY);
        assertThat(status.driver()).isNull();
        assertThat(status.shiftId()).isNull();
        assertThat(status.currentRideId()).isNull();
        // La dernière position en service reste affichée, même hors service.
        assertThat(status.lastPosition().recordedAt()).isEqualTo(NOW.minusSeconds(30));
        assertThat(status.receivedAt()).isEqualTo(NOW.minusSeconds(28));
        assertThat(status.silent()).isFalse();
    }

    @Test
    void onShiftWithoutRideTheDriverIsAvailable() {
        VehicleLiveStatus status =
                LiveStatusService.status(VEHICLE_VIEW, new VehicleDuty(VEHICLE, SHIFT, DRIVER, null), AWA, null, false);

        assertThat(status.availability()).isEqualTo(LiveAvailability.AVAILABLE);
        assertThat(status.driver()).isEqualTo(AWA);
        assertThat(status.shiftId()).isEqualTo(SHIFT);
        assertThat(status.currentRideId()).isNull();
        assertThat(status.lastPosition()).isNull();
        assertThat(status.receivedAt()).isNull();
        assertThat(status.silent()).isFalse();
    }

    @Test
    void onShiftWithARideTheDriverIsOnRide() {
        VehicleLiveStatus status =
                LiveStatusService.status(VEHICLE_VIEW, new VehicleDuty(VEHICLE, SHIFT, DRIVER, RIDE), AWA, POSITION, false);

        assertThat(status.availability()).isEqualTo(LiveAvailability.ON_RIDE);
        assertThat(status.currentRideId()).isEqualTo(RIDE);
        assertThat(status.vehicle()).isEqualTo(new VehicleLiveStatus.VehicleView(VEHICLE, "ZG-RULE-1", "T9"));
        assertThat(status.lastPosition().point()).isEqualTo(new GeoPoint(12.5678901, -16.2345678));
        assertThat(status.lastPosition().source()).isEqualTo(PositionSource.TABLET);
        assertThat(status.lastPosition().speedMetersPerSecond()).isEqualTo(4.5);
        assertThat(status.lastPosition().headingDegrees()).isEqualTo(90.0);
        assertThat(status.lastPosition().accuracyMeters()).isEqualTo(8.0);
    }

    /** Chauffeur inconnu de l'annuaire : service et disponibilité gardés, chauffeur nul. */
    @Test
    void anUnknownDriverLeavesTheShift() {
        VehicleLiveStatus status =
                LiveStatusService.status(VEHICLE_VIEW, new VehicleDuty(VEHICLE, SHIFT, DRIVER, null), null, null, false);

        assertThat(status.driver()).isNull();
        assertThat(status.shiftId()).isEqualTo(SHIFT);
        assertThat(status.availability()).isEqualTo(LiveAvailability.AVAILABLE);
    }

    @Test
    void noNameNorCoordinateInToString() {
        VehicleLiveStatus status =
                LiveStatusService.status(VEHICLE_VIEW, new VehicleDuty(VEHICLE, SHIFT, DRIVER, RIDE), AWA, POSITION, false);
        VehicleLiveStatus.Page page = new VehicleLiveStatus.Page(List.of(status), null);

        for (Object value : List.of(status, page, status.driver(), status.lastPosition(), POSITION)) {
            assertThat(value.toString()).doesNotContain("Awa", "Diop", "5678901", "2345678", "4.5", "90.0");
        }
        assertThat(status.toString()).contains(VEHICLE.toString(), SHIFT.toString(), RIDE.toString());
    }

    @Test
    void silentFollowsTheTabletSilentAlert() {
        VehicleLiveStatus status = LiveStatusService.status(
                VEHICLE_VIEW, new VehicleDuty(VEHICLE, SHIFT, DRIVER, null), AWA, POSITION, true);

        assertThat(status.silent()).isTrue();
        assertThat(status.availability()).isEqualTo(LiveAvailability.AVAILABLE);
    }

    @Test
    void theListedVehiclesAreTheFleetInOperation() {
        assertThat(LiveStatusService.LISTED_STATUSES)
                .containsExactlyInAnyOrder(VehicleStatus.ACTIVE, VehicleStatus.MAINTENANCE);
    }
}
