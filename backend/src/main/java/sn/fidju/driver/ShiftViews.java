package sn.fidju.driver;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import sn.fidju.driver.ShiftRideStatistics.ShiftRideCounts;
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
     * {@code null} et {@code offSchedule} toujours {@code false}. {@code currentRideId} : course en cours du chauffeur d'un
     * service ouvert ({@link ShiftCurrentRides}), {@code null} sinon. {@code waveQrPaymentEnabled} (ADR 0089, contrat
     * 3.26.0) : rendu par {@code openShift} et {@code getCurrentShift} seulement ({@link #withWaveQrPaymentEnabled}) ;
     * {@code null}, donc absent de la réponse, partout ailleurs ({@code closeShift}, {@code getShiftSummary}, {@code
     * listShifts}). {@code closedByRole} (contrat 3.27.0) : rôle de l'auteur de la fermeture, {@code null} pour un
     * service ouvert ; rendu par toutes les lectures du service, sans l'identité du gestionnaire.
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
            boolean offSchedule,
            UUID currentRideId,
            ShiftClosedBy closedByRole,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean waveQrPaymentEnabled) {

        /**
         * Service sans le rôle de l'auteur de la fermeture ni le champ du réglage (ce dernier absent de la réponse) :
         * forme des tests sans base.
         */
        Shift(
                UUID id,
                UUID driverId,
                VehicleSummary vehicle,
                ShiftStatus status,
                Instant startedAt,
                Instant endedAt,
                long startOdometerKm,
                Long endOdometerKm,
                UUID plannedShiftId,
                boolean offSchedule,
                UUID currentRideId) {
            this(id, driverId, vehicle, status, startedAt, endedAt, startOdometerKm, endOdometerKm, plannedShiftId,
                    offSchedule, currentRideId, null, null);
        }

        static Shift of(ShiftEntity shift, VehicleSummary vehicle, UUID currentRideId) {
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
                    false,
                    currentRideId,
                    shift.closedBy(),
                    null);
        }

        /** Le même service avec la valeur du réglage « paiement Wave par QR fixe actif » à la lecture. */
        Shift withWaveQrPaymentEnabled(boolean enabled) {
            return new Shift(
                    id,
                    driverId,
                    vehicle,
                    status,
                    startedAt,
                    endedAt,
                    startOdometerKm,
                    endOdometerKm,
                    plannedShiftId,
                    offSchedule,
                    currentRideId,
                    closedByRole,
                    enabled);
        }
    }

    /** {@code ShiftSummary.ridesByOrigin} : courses par origine. */
    record RidesByOrigin(
            @JsonProperty("APP") int app, @JsonProperty("OPERATEUR") int operator, @JsonProperty("HELEE") int hailed) {

        static RidesByOrigin of(ShiftRideCounts rides) {
            return new RidesByOrigin(rides.appRideCount(), rides.operatorRideCount(), rides.hailedRideCount());
        }
    }

    /**
     * Schéma {@code ShiftSummary}. Les compteurs de courses viennent du module Courses ({@link ShiftRideStatistics}),
     * les paiements mobiles du module Paiement ({@link ShiftCollections#mobileMoneyOf}) ; les espèces à remettre sont
     * calculées par {@link ShiftSummaries}, comme le montant attendu de la remise de caisse (ADR 0012).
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
         * Récapitulatif d'un service : {@code rideCount} est la somme des courses terminées ou payées des trois
         * origines.
         *
         * @param cashHandoverId remise de caisse du service, {@code null} tant qu'il est ouvert
         * @throws IllegalArgumentException si un montant est négatif
         */
        static ShiftSummary of(
                Shift shift,
                ShiftRideCounts rides,
                long cashCollectedXof,
                long mobileMoneyCollectedXof,
                UUID cashHandoverId) {
            if (cashCollectedXof < 0 || mobileMoneyCollectedXof < 0) {
                throw new IllegalArgumentException("Montants négatifs.");
            }
            return new ShiftSummary(
                    shift,
                    rides.completedRideCount(),
                    RidesByOrigin.of(rides),
                    rides.cancelledRideCount(),
                    cashCollectedXof,
                    mobileMoneyCollectedXof,
                    rides.unpaidRideCount(),
                    cashHandoverId);
        }
    }

    /** Schéma {@code ShiftPage}. */
    record ShiftPage(List<Shift> items, String nextCursor) {

        ShiftPage {
            items = List.copyOf(items);
        }
    }
}
