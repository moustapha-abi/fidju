package sn.fidju.driver;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import sn.fidju.fleet.Vehicle;

/** Corps de réponse des routes du module, à la forme des schémas du contrat. */
final class ShiftViews {

    private ShiftViews() {}

    /** Schéma {@code VehicleSummary}. */
    record VehicleSummary(UUID id, String plateNumber, String fleetNumber) {

        static VehicleSummary of(Vehicle vehicle) {
            return new VehicleSummary(vehicle.id(), vehicle.plateNumber(), vehicle.fleetNumber());
        }
    }

    /**
     * Schéma {@code Shift}. Le planning (L1-DRV-04) n'existe pas encore : {@code plannedShiftId} vaut toujours
     * {@code null} et {@code offSchedule} toujours {@code false}.
     */
    record Shift(
            UUID id,
            UUID driverId,
            VehicleSummary vehicle,
            ShiftStatus status,
            Instant startedAt,
            Instant endedAt,
            long startOdometerKm,
            Long endOdometerKm,
            UUID plannedShiftId,
            boolean offSchedule) {

        static Shift of(ShiftEntity shift, VehicleSummary vehicle) {
            return new Shift(
                    shift.getId(),
                    shift.driverId(),
                    vehicle,
                    shift.status(),
                    shift.startedAt(),
                    shift.endedAt(),
                    shift.startOdometerKm(),
                    shift.endOdometerKm(),
                    null,
                    false);
        }
    }

    /** {@code ShiftSummary.ridesByOrigin} : courses par origine. */
    record RidesByOrigin(
            @JsonProperty("APP") int app, @JsonProperty("OPERATEUR") int operator, @JsonProperty("HELEE") int hailed) {

        static final RidesByOrigin NONE = new RidesByOrigin(0, 0, 0);
    }

    /**
     * Schéma {@code ShiftSummary}. Les modules {@code ride} et {@code payment} n'existent pas encore : compteurs et
     * montants à zéro. La remise de caisse (ADR 0012, L1-DRV-02) n'est pas encore créée : {@code cashHandoverId}
     * {@code null}.
     */
    record ShiftSummary(
            Shift shift,
            int rideCount,
            RidesByOrigin ridesByOrigin,
            int cancelledRideCount,
            long cashCollectedXof,
            long mobileMoneyCollectedXof,
            int unpaidRideCount,
            UUID cashHandoverId) {

        static ShiftSummary withoutRides(Shift shift) {
            return new ShiftSummary(shift, 0, RidesByOrigin.NONE, 0, 0L, 0L, 0, null);
        }
    }

    /** Schéma {@code ShiftPage}. */
    record ShiftPage(List<Shift> items, String nextCursor) {

        ShiftPage {
            items = List.copyOf(items);
        }
    }
}
