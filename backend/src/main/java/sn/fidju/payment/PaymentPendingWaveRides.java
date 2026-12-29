package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.ShiftWavePayments;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.UnpaidRide;
import sn.fidju.ride.RideQueries.UnpaidRideCriteria;
import sn.fidju.ride.RideQueries.UnpaidRidePosition;

/**
 * Implémentation de la SPI {@link ShiftWavePayments} du module Chauffeurs (issue #583) : les courses du service
 * {@code TERMINEE} sans paiement réussi, lues par l'API publique du module Courses
 * ({@link RideQueries#findUnpaidRides}, par lots), puis filtrées d'après le dernier paiement mobile de chacune (table
 * {@code payments}) : {@link PaymentRules#isWavePaymentPending} pour une course prévue {@code WAVE},
 * {@link PaymentRules#isOnlineWavePaymentPending} pour toute autre (contrat 3.34.0). Lu dans la transaction de
 * l'appelant ; ni écriture, ni donnée du passager.
 */
@Component
class PaymentPendingWaveRides implements ShiftWavePayments {

    /** Courses lues à la fois : un service en compte peu, la lecture en fait rarement plus d'une. */
    static final int READ_BATCH = 100;

    private final RideQueries rides;
    private final PaymentRepository payments;

    PaymentPendingWaveRides(RideQueries rides, PaymentRepository payments) {
        this.rides = rides;
        this.payments = payments;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<PendingWaveRide> pendingRidesOf(UUID shiftId, Instant at) {
        Objects.requireNonNull(shiftId, "shiftId");
        Objects.requireNonNull(at, "at");
        UnpaidRideCriteria criteria = new UnpaidRideCriteria(null, shiftId, null, null, null);
        List<PendingWaveRide> pending = new ArrayList<>();
        UnpaidRidePosition after = null;
        while (true) {
            List<UnpaidRide> read = rides.findUnpaidRides(criteria, after, READ_BATCH);
            // Une course prévue Wave sans échéance ou déjà échue n'est pas en attente : son paiement n'est pas lu.
            List<UnpaidRide> candidates = read.stream()
                    .filter(ride -> !plannedWave(ride)
                            || (ride.mobilePaymentDeadlineAt() != null
                                    && at.isBefore(ride.mobilePaymentDeadlineAt())))
                    .toList();
            Map<UUID, PaymentRepository.LastMobilePayment> last = payments.findLastMobileOfRides(
                    candidates.stream().map(UnpaidRide::rideId).toList());
            for (UnpaidRide ride : candidates) {
                if (isPending(ride, last.get(ride.rideId()), at)) {
                    // Hors mode prévu Wave, aucun délai d'attente : l'échéance rendue est nulle.
                    pending.add(new PendingWaveRide(
                            ride.rideId(),
                            amountDueXof(ride.ride()),
                            plannedWave(ride) ? ride.mobilePaymentDeadlineAt() : null));
                }
            }
            if (read.size() < READ_BATCH) {
                return List.copyOf(pending);
            }
            after = read.get(read.size() - 1).position();
        }
    }

    private static boolean plannedWave(UnpaidRide ride) {
        return PaymentMethod.WAVE.name().equals(ride.paymentMethod());
    }

    private static boolean isPending(UnpaidRide ride, PaymentRepository.LastMobilePayment last, Instant at) {
        if (plannedWave(ride)) {
            return PaymentRules.isWavePaymentPending(
                    ride.mobilePaymentDeadlineAt(),
                    at,
                    last == null ? null : last.method(),
                    last == null ? null : last.status());
        }
        return last != null
                && PaymentRules.isOnlineWavePaymentPending(
                        last.method(), last.channel(), last.status(), last.expiresAt(), at);
    }

    /** Montant dû de la vue {@code Ride} de la course ({@code Ride.amountDueXof}), entier de francs CFA. */
    private static long amountDueXof(JsonNode ride) {
        JsonNode amount = ride.path("amountDueXof");
        if (!amount.isIntegralNumber() || !amount.canConvertToLong()) {
            throw new IllegalStateException("Montant dû illisible dans la vue de la course.");
        }
        return amount.longValue();
    }
}
