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
 * {@code TERMINEE} au mode prévu {@code WAVE} et sans paiement réussi, lues par l'API publique du module Courses
 * ({@link RideQueries#findUnpaidRides}, par lots), puis filtrées par {@link PaymentRules#isWavePaymentPending} d'après
 * le dernier paiement mobile de chacune (table {@code payments}). Lu dans la transaction de l'appelant ; ni écriture, ni
 * donnée du passager.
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
        UnpaidRideCriteria criteria =
                new UnpaidRideCriteria(null, shiftId, PaymentMethod.WAVE.name(), null, null);
        List<PendingWaveRide> pending = new ArrayList<>();
        UnpaidRidePosition after = null;
        while (true) {
            List<UnpaidRide> read = rides.findUnpaidRides(criteria, after, READ_BATCH);
            // Une course sans échéance ou déjà échue n'est pas en attente : le dernier paiement n'est pas lu pour elle.
            List<UnpaidRide> waiting = read.stream()
                    .filter(ride -> ride.mobilePaymentDeadlineAt() != null
                            && at.isBefore(ride.mobilePaymentDeadlineAt()))
                    .toList();
            Map<UUID, PaymentRepository.LastMobilePayment> last = payments.findLastMobileOfRides(
                    waiting.stream().map(UnpaidRide::rideId).toList());
            for (UnpaidRide ride : waiting) {
                PaymentRepository.LastMobilePayment lastMobile = last.get(ride.rideId());
                if (PaymentRules.isWavePaymentPending(
                        ride.mobilePaymentDeadlineAt(),
                        at,
                        lastMobile == null ? null : lastMobile.method(),
                        lastMobile == null ? null : lastMobile.status())) {
                    pending.add(new PendingWaveRide(
                            ride.rideId(), amountDueXof(ride.ride()), ride.mobilePaymentDeadlineAt()));
                }
            }
            if (read.size() < READ_BATCH) {
                return List.copyOf(pending);
            }
            after = read.get(read.size() - 1).position();
        }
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
