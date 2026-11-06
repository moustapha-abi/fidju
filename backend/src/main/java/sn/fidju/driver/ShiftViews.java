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
     * Schéma {@code ShiftSummary}. Les compteurs de courses ({@code rideCount}, {@code ridesByOrigin},
     * {@code cancelledRideCount}, {@code unpaidRideCount}) restent à zéro tant que le module Courses ne les fournit pas
     * ({@code ShiftRideStatistics}, {@code evenements-modules.md}, section 3.3), et {@code mobileMoneyCollectedXof} tant
     * que le paiement mobile n'existe pas (L1-PAY-02).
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

        /**
         * Récapitulatif de la fermeture ({@code closeShift}) : identifiant de la remise de caisse créée (ADR 0012) et
         * espèces à remettre, égales à son montant attendu ({@code cashCollectedXof} du contrat).
         */
        static ShiftSummary closed(Shift shift, CashHandoverEntity handover) {
            return new ShiftSummary(
                    shift, 0, RidesByOrigin.NONE, 0, handover.expectedAmountXof(), 0L, 0, handover.getId());
        }
    }

    /** Schéma {@code ShiftPage}. */
    record ShiftPage(List<Shift> items, String nextCursor) {

        ShiftPage {
            items = List.copyOf(items);
        }
    }
}
