package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sn.fidju.driver.ShiftWavePayments.PendingWaveRide;
import sn.fidju.payment.PaymentRepository.LastMobilePayment;
import sn.fidju.ride.RideQueries;
import sn.fidju.shared.PhoneNumber;

/**
 * Courses d'un service au paiement Wave en attente ({@link PaymentPendingWaveRides}, SPI {@code ShiftWavePayments}),
 * avec des courses et des paiements simulés : sans base ni contexte Spring.
 */
class PaymentPendingWaveRidesTests {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final Instant FUTURE = NOW.plusSeconds(300);
    private static final UUID SHIFT = UUID.randomUUID();

    private final FakeRides rides = new FakeRides();
    private final Map<UUID, LastMobilePayment> lastMobile = new HashMap<>();
    private final PaymentRepository repository = new PaymentRepository(null) {
        @Override
        Map<UUID, LastMobilePayment> findLastMobileOfRides(Collection<UUID> rideIds) {
            Map<UUID, LastMobilePayment> found = new HashMap<>();
            rideIds.stream().filter(lastMobile::containsKey).forEach(id -> found.put(id, lastMobile.get(id)));
            return found;
        }
    };
    private final PaymentPendingWaveRides pending = new PaymentPendingWaveRides(rides, repository);

    @Test
    void aServiceWithoutUnpaidRideHasNoPendingRide() {
        assertThat(pending.pendingRidesOf(SHIFT, NOW)).isEmpty();
        assertThat(rides.criteria).singleElement().satisfies(criteria -> {
            assertThat(criteria.shiftId()).isEqualTo(SHIFT);
            // Tous les modes prévus : une course prévue en espèces peut avoir un Wave en ligne en attente.
            assertThat(criteria.paymentMethod()).isNull();
        });
    }

    @Test
    void aRideWithAFutureDeadlineAndNoMobilePaymentIsPendingWithItsAmountAndDeadline() {
        UUID ride = rides.add(FUTURE, 450);

        assertThat(pending.pendingRidesOf(SHIFT, NOW)).containsExactly(new PendingWaveRide(ride, 450, FUTURE));
    }

    /** Décision A (question 58, 10 décembre 2026) : sans échéance, la course ne bloque pas la fermeture. */
    @Test
    void aRideWithoutDeadlineIsNotPending() {
        UUID ride = rides.add(null, 500);
        lastMobile.put(ride, last(PaymentMethod.WAVE, PaymentStatus.PENDING));

        assertThat(pending.pendingRidesOf(SHIFT, NOW)).isEmpty();
    }

    @Test
    void aRideWithAnExpiredDeadlineIsNotPending() {
        rides.add(NOW.minusSeconds(1), 500);
        rides.add(NOW, 500);

        assertThat(pending.pendingRidesOf(SHIFT, NOW)).isEmpty();
    }

    @Test
    void theLastMobilePaymentDecidesWhetherARideIsPending() {
        UUID wavePending = rides.add(FUTURE, 500);
        UUID waveFailed = rides.add(FUTURE, 500);
        UUID waveCancelled = rides.add(FUTURE, 500);
        UUID waveExpired = rides.add(FUTURE, 500);
        UUID orangeMoneyPending = rides.add(FUTURE, 500);
        lastMobile.put(wavePending, last(PaymentMethod.WAVE, PaymentStatus.PENDING));
        lastMobile.put(waveFailed, last(PaymentMethod.WAVE, PaymentStatus.FAILED));
        lastMobile.put(waveCancelled, last(PaymentMethod.WAVE, PaymentStatus.CANCELLED));
        lastMobile.put(waveExpired, last(PaymentMethod.WAVE, PaymentStatus.EXPIRED));
        lastMobile.put(orangeMoneyPending, last(PaymentMethod.ORANGE_MONEY, PaymentStatus.PENDING));

        assertThat(pending.pendingRidesOf(SHIFT, NOW))
                .extracting(PendingWaveRide::rideId)
                .containsExactly(wavePending);
    }

    /** Contrat 3.34.0 : Wave en ligne en attente sur une course prévue en espèces, sans échéance. */
    @Test
    void aCashRideWithAnOnlineWavePaymentPendingIsPendingWithoutDeadline() {
        UUID unknownExpiry = rides.add("CASH", null, 450);
        UUID notExpired = rides.add("CASH", null, 500);
        lastMobile.put(unknownExpiry, last(PaymentMethod.WAVE, PaymentStatus.PENDING));
        lastMobile.put(notExpired, online(PaymentStatus.PENDING, NOW.plusMillis(1)));

        assertThat(pending.pendingRidesOf(SHIFT, NOW))
                .containsExactly(
                        new PendingWaveRide(unknownExpiry, 450, null), new PendingWaveRide(notExpired, 500, null));
    }

    @Test
    void aCashRideIsNotPendingWithoutAnUnexpiredOnlineWavePayment() {
        rides.add("CASH", null, 500);
        lastMobile.put(rides.add("CASH", null, 500), online(PaymentStatus.PENDING, NOW));
        lastMobile.put(rides.add("CASH", null, 500), online(PaymentStatus.FAILED, FUTURE));
        lastMobile.put(rides.add("CASH", null, 500), online(PaymentStatus.CANCELLED, FUTURE));
        lastMobile.put(rides.add("CASH", null, 500), online(PaymentStatus.EXPIRED, FUTURE));
        lastMobile.put(rides.add("CASH", null, 500), last(PaymentMethod.ORANGE_MONEY, PaymentStatus.PENDING));

        assertThat(pending.pendingRidesOf(SHIFT, NOW)).isEmpty();
    }

    /** Course prévue Wave : la règle du délai d'attente ne change pas, session en ligne en attente ou non. */
    @Test
    void anOnlineWavePaymentDoesNotChangeTheRuleOfAWaveRide() {
        lastMobile.put(rides.add(NOW.minusSeconds(1), 500), online(PaymentStatus.PENDING, FUTURE));
        lastMobile.put(rides.add(null, 500), online(PaymentStatus.PENDING, FUTURE));
        UUID waiting = rides.add(FUTURE, 500);
        lastMobile.put(waiting, online(PaymentStatus.PENDING, NOW.minusSeconds(1)));

        assertThat(pending.pendingRidesOf(SHIFT, NOW)).containsExactly(new PendingWaveRide(waiting, 500, FUTURE));
    }

    private static LastMobilePayment last(PaymentMethod method, PaymentStatus status) {
        return new LastMobilePayment(method, PaymentChannel.ONLINE_CHECKOUT, status, null);
    }

    private static LastMobilePayment online(PaymentStatus status, Instant expiresAt) {
        return new LastMobilePayment(PaymentMethod.WAVE, PaymentChannel.ONLINE_CHECKOUT, status, expiresAt);
    }

    /** Toutes les courses en attente sont rendues, y compris au-delà d'un lot de lecture. */
    @Test
    void allPendingRidesAreReturnedAcrossReadBatches() {
        List<UUID> expected = new ArrayList<>();
        for (int i = 0; i < PaymentPendingWaveRides.READ_BATCH + 20; i++) {
            UUID ride = rides.add(i % 2 == 0 ? FUTURE : null, 500);
            if (i % 2 == 0) {
                expected.add(ride);
            }
        }

        assertThat(pending.pendingRidesOf(SHIFT, NOW))
                .extracting(PendingWaveRide::rideId)
                .containsExactlyInAnyOrderElementsOf(expected);
        assertThat(rides.criteria).hasSize(2);
    }

    /** Courses non payées simulées, triées comme le module Courses (heure de fin puis identifiant). */
    private static final class FakeRides implements RideQueries {

        private final List<UnpaidRide> all = new ArrayList<>();
        private final List<UnpaidRideCriteria> criteria = new ArrayList<>();

        UUID add(Instant deadline, long amountDueXof) {
            return add("WAVE", deadline, amountDueXof);
        }

        UUID add(String plannedMethod, Instant deadline, long amountDueXof) {
            UUID id = UUID.randomUUID();
            JsonNode view = JsonNodeFactory.instance
                    .objectNode()
                    .put("id", id.toString())
                    .put("amountDueXof", amountDueXof);
            all.add(new UnpaidRide(
                    id, plannedMethod, SHIFT, Instant.parse("2026-12-10T09:00:00Z").plusSeconds(all.size()), deadline, view));
            return id;
        }

        @Override
        public List<UnpaidRide> findUnpaidRides(UnpaidRideCriteria criteria, UnpaidRidePosition after, int limit) {
            this.criteria.add(criteria);
            Comparator<UnpaidRidePosition> order = Comparator.comparing(UnpaidRidePosition::endedAt)
                    .thenComparing(p -> p.rideId().toString());
            return all.stream()
                    .sorted(Comparator.comparing(UnpaidRide::position, order))
                    .filter(r -> after == null || order.compare(r.position(), after) > 0)
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<ReceiptRide> findReceiptRide(UUID rideId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<RideSearch> findSearch(UUID rideId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<RideParties> findParties(UUID rideId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<PhoneNumber> findReceiptRecipient(UUID rideId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<PhoneNumber> findOperatorCustomerPhone(UUID rideId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<OfferedRide> findOffered(UUID rideId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<JsonNode> findForDriver(UUID rideId, UUID driverId, UUID vehicleId) {
            throw new UnsupportedOperationException();
        }
    }
}
