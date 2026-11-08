package sn.fidju.ride;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.ShiftRideStatistics;

/**
 * Implémentation de la SPI {@link ShiftRideStatistics} du module Chauffeurs : courses d'un service, lues dans la table
 * {@code rides} par leur service ({@code shift_id}, index {@code rides_shift_idx}) et comptées par
 * {@link #counts(List)}. Lu dans la transaction de l'appelant.
 */
@Component
class RideShiftStatistics implements ShiftRideStatistics {

    private final RideRepository rides;

    RideShiftStatistics(RideRepository rides) {
        this.rides = rides;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ShiftRideCounts countsOf(UUID shiftId) {
        Objects.requireNonNull(shiftId, "shiftId");
        return counts(rides.findLinesOfShift(shiftId));
    }

    /**
     * Compteurs du récapitulatif d'un service (contrat, schéma {@code ShiftSummary}) :
     *
     * <ul>
     *   <li>par origine, les courses {@code TERMINEE} ou {@code PAYEE} ({@code rideCount}, {@code ridesByOrigin}) ;
     *   <li>les courses {@code ANNULEE} ({@code cancelledRideCount}) ;
     *   <li>les courses {@code TERMINEE} sans paiement réussi ({@code unpaidRideCount}, liste « Courses non payées »,
     *       ADR 0009) : un paiement réussi fait passer la course à {@code PAYEE}, si bien qu'une course {@code TERMINEE}
     *       n'en a pas ; le statut du dernier paiement est tout de même contrôlé.
     * </ul>
     *
     * <p>Une course encore en cours ({@code ACCEPTEE}, {@code SUR_PLACE}, {@code EN_COURSE}) n'entre dans aucun compteur.
     *
     * @throws ArithmeticException si un compteur dépasse un {@code int}
     */
    static ShiftRideCounts counts(List<ShiftRideLine> lines) {
        int app = 0;
        int operator = 0;
        int hailed = 0;
        int cancelled = 0;
        int unpaid = 0;
        for (ShiftRideLine line : lines) {
            RideStatus status = line.status();
            if (status == RideStatus.TERMINEE || status == RideStatus.PAYEE) {
                switch (line.origin()) {
                    case APP -> app = Math.addExact(app, 1);
                    case OPERATEUR -> operator = Math.addExact(operator, 1);
                    case HELEE -> hailed = Math.addExact(hailed, 1);
                }
            }
            if (status == RideStatus.ANNULEE) {
                cancelled = Math.addExact(cancelled, 1);
            }
            if (status == RideStatus.TERMINEE && !RideRepository.PAYMENT_SUCCEEDED.equals(line.paymentStatus())) {
                unpaid = Math.addExact(unpaid, 1);
            }
        }
        return new ShiftRideCounts(app, operator, hailed, cancelled, unpaid);
    }
}
