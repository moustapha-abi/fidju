package sn.fidju.driver;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.ShiftViews.Shift;
import sn.fidju.driver.ShiftViews.ShiftSummary;
import sn.fidju.driver.ShiftViews.VehicleSummary;
import sn.fidju.fleet.FleetService;

/**
 * Récapitulatif d'un service (schéma {@code ShiftSummary}, L1-DRV-01) : réponse de {@code closeShift} et de
 * {@code getShiftSummary}.
 *
 * <ul>
 *   <li>Courses ({@code rideCount}, {@code ridesByOrigin}, {@code cancelledRideCount}, {@code unpaidRideCount}) : lues
 *       dans le module Courses par la SPI {@link ShiftRideStatistics}.
 *   <li>Espèces à remettre ({@code cashCollectedXof}) : le montant attendu de la remise de caisse du service
 *       ({@code CashHandover.expectedAmountXof}, ADR 0012) quand elle existe ; tant que le service est ouvert, le même
 *       calcul, fait par la même SPI ({@link ShiftCollections#cashOf}) que celle qui fixe et recalcule ce montant. Jamais
 *       un second calcul.
 *   <li>Paiements mobiles ({@code mobileMoneyCollectedXof}) : lus dans le module Paiement
 *       ({@link ShiftCollections#mobileMoneyOf}).
 *   <li>Remise ({@code cashHandoverId}) : celle du service, {@code null} tant qu'il est ouvert.
 * </ul>
 *
 * <p>Lecture ({@link #find}) : périmètre du lecteur ({@link CashHandoverReader#canReadShift}) ; un service inconnu et un
 * service hors périmètre (d'un autre chauffeur, ou sur un autre véhicule que celui de la tablette appelante) reçoivent la
 * même réponse ({@code 404 RESOURCE_NOT_FOUND}, comme {@code closeShift} et {@code getCashHandover}). Rien n'est
 * journalisé.
 */
@Service
class ShiftSummaries {

    private final ShiftRepository shifts;
    private final CashHandoverRepository handovers;
    private final ShiftRideStatistics rides;
    private final ShiftCollections collections;
    private final FleetService fleet;
    private final ShiftCurrentRides currentRides;

    ShiftSummaries(
            ShiftRepository shifts,
            CashHandoverRepository handovers,
            ShiftRideStatistics rides,
            ShiftCollections collections,
            FleetService fleet,
            ShiftCurrentRides currentRides) {
        this.shifts = shifts;
        this.handovers = handovers;
        this.rides = rides;
        this.collections = collections;
        this.fleet = fleet;
        this.currentRides = currentRides;
    }

    /**
     * Récapitulatif du service vu par le lecteur ({@code getShiftSummary}), ouvert ou fermé : vide si le service est
     * inconnu ou hors du périmètre du lecteur, pour que les deux cas reçoivent la même réponse.
     */
    @Transactional(readOnly = true)
    public Optional<ShiftSummary> find(UUID shiftId, CashHandoverReader reader) {
        Optional<ShiftEntity> found = shifts.findById(shiftId);
        if (found.isEmpty() || !reader.canReadShift(found.get().driverId(), found.get().vehicleId())) {
            return Optional.empty();
        }
        ShiftEntity shift = found.get();
        return Optional.of(summaryOf(shift, handovers.findByShiftId(shift.getId()).orElse(null)));
    }

    /**
     * Récapitulatif du service, dans la transaction de l'appelant (à la fermeture : celle de {@code closeShift}, sous le
     * verrou du service, avec la remise qu'elle vient de créer).
     *
     * @param handover remise de caisse du service, {@code null} s'il n'en a pas (service ouvert)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ShiftSummary summaryOf(ShiftEntity shift, CashHandoverEntity handover) {
        UUID shiftId = shift.getId();
        // Le véhicule existe toujours : clé étrangère shifts_vehicle_fk, et la flotte ne supprime aucun véhicule.
        Shift view = Shift.of(
                shift, VehicleSummary.of(fleet.getVehicle(shift.vehicleId())), currentRides.of(shift));
        return ShiftSummary.of(
                view,
                rides.countsOf(shiftId),
                cashToHandOver(shiftId, handover),
                collections.mobileMoneyOf(shiftId),
                handover == null ? null : handover.getId());
    }

    /**
     * Espèces à remettre ({@code cashCollectedXof}) : montant attendu de la remise ; sans remise, le même calcul
     * ({@link ShiftCollections#cashOf}), celui qui fixera ce montant à la fermeture.
     */
    long cashToHandOver(UUID shiftId, CashHandoverEntity handover) {
        if (handover != null) {
            return handover.expectedAmountXof();
        }
        return collections.cashOf(shiftId).expectedAmountXof();
    }
}
