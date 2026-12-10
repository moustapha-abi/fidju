package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Table {@code dispatch_offers} (migration V34) et son accès JDBC, sur la vraie base : contraintes d'unicité (une
 * proposition en attente par course et par chauffeur, un rang par course), échéances, clôture, retrait et verrouillage
 * des lignes échues.
 */
@SpringBootTest(properties = "fidju.dispatch.offer-expiry.interval=1h")
@Import(TestDatabaseConfiguration.class)
class DispatchOffersIntegrationTests {

    /**
     * Dans un futur lointain : les contextes Spring des autres classes de test restent vivants dans la même machine
     * virtuelle, sur la même base, avec leur tâche d'expiration ; aucune proposition de ce test ne doit leur paraître
     * échue.
     */
    private static final Instant NOW = Instant.parse("2099-01-01T10:00:00Z").truncatedTo(ChronoUnit.MILLIS);

    @Autowired
    private DispatchOffers offers;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private RegistryTestRides rides;
    private TransactionTemplate transaction;
    private UUID rideOne;
    private UUID rideTwo;
    private UUID vehicle;
    private UUID shift;
    private final UUID driverOne = UUID.randomUUID();
    private final UUID driverTwo = UUID.randomUUID();

    @BeforeEach
    void rowsToReferTo() {
        rides = new RegistryTestRides(jdbc, publisher, transactionManager);
        transaction = new TransactionTemplate(transactionManager);
        rideOne = rides.insertSearchingRide();
        rideTwo = rides.insertSearchingRide();
        vehicle = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'ZG-DSP-1', 'Bajaj', 3, 0, 'ACTIVE', now())", vehicle);
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", shift, driverOne, vehicle);
    }

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM fidju.dispatch_offers");
        rides.delete(rideOne);
        rides.delete(rideTwo);
        jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shift);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle);
    }

    private DispatchOffers.NewOffer offer(UUID ride, UUID driver, int attempt, Instant expiresAt) {
        return new DispatchOffers.NewOffer(
                UUID.randomUUID(), ride, driver, vehicle, shift, attempt, 120, 600, NOW, expiresAt);
    }

    private String status(UUID offerId) {
        return jdbc.queryForObject("SELECT status FROM fidju.dispatch_offers WHERE id = ?", String.class, offerId);
    }

    @Test
    void anOfferIsWrittenPendingWithItsTimesAndNoClosingTime() {
        DispatchOffers.NewOffer written = offer(rideOne, driverOne, 1, NOW.plusSeconds(20));

        offers.insert(written);

        assertThat(status(written.id())).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject(
                        "SELECT closed_at IS NULL FROM fidju.dispatch_offers WHERE id = ?", Boolean.class,
                        written.id()))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT expires_at FROM fidju.dispatch_offers WHERE id = ?", java.sql.Timestamp.class,
                        written.id())
                .toInstant())
                .isEqualTo(NOW.plusSeconds(20));
        assertThat(offers.countForRide(rideOne)).isEqualTo(1);
        assertThat(offers.hasPending(rideOne)).isTrue();
        assertThat(offers.hasPending(rideTwo)).isFalse();
        assertThat(offers.driversOfferedForRide(rideOne)).containsExactly(driverOne);
        assertThat(offers.driversWithPendingOffer()).containsExactly(driverOne);
    }

    @Test
    void aRideHasASinglePendingOfferAndADriverHasASinglePendingOffer() {
        offers.insert(offer(rideOne, driverOne, 1, NOW.plusSeconds(20)));

        assertThatThrownBy(() -> offers.insert(offer(rideOne, driverTwo, 2, NOW.plusSeconds(20))))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("dispatch_offers_ride_pending_uk");
        assertThatThrownBy(() -> offers.insert(offer(rideTwo, driverOne, 1, NOW.plusSeconds(20))))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("dispatch_offers_driver_pending_uk");
    }

    @Test
    void aRankIsUsedOncePerRideEvenOnceClosed() {
        DispatchOffers.NewOffer first = offer(rideOne, driverOne, 1, NOW.plusSeconds(20));
        offers.insert(first);
        offers.close(first.id(), OfferStatus.EXPIRED, NOW.plusSeconds(21));

        assertThatThrownBy(() -> offers.insert(offer(rideOne, driverTwo, 1, NOW.plusSeconds(60))))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("dispatch_offers_ride_attempt_uk");
        offers.insert(offer(rideOne, driverTwo, 2, NOW.plusSeconds(60)));
        assertThat(offers.countForRide(rideOne)).isEqualTo(2);
        assertThat(offers.driversOfferedForRide(rideOne)).containsExactlyInAnyOrder(driverOne, driverTwo);
    }

    @Test
    void anOfferIsClosedOnceAndKeepsItsFirstFinalStatus() {
        DispatchOffers.NewOffer written = offer(rideOne, driverOne, 1, NOW.plusSeconds(20));
        offers.insert(written);

        assertThat(offers.close(written.id(), OfferStatus.EXPIRED, NOW.plusSeconds(21))).isTrue();
        assertThat(offers.close(written.id(), OfferStatus.DECLINED, NOW.plusSeconds(22))).isFalse();

        assertThat(status(written.id())).isEqualTo("EXPIRED");
        assertThat(offers.hasPending(rideOne)).isFalse();
        assertThat(offers.driversWithPendingOffer()).isEmpty();
        assertThatThrownBy(() -> offers.close(written.id(), OfferStatus.PENDING, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pendingOffersOfARideAreWithdrawnAndOnlyThose() {
        DispatchOffers.NewOffer first = offer(rideOne, driverOne, 1, NOW.plusSeconds(20));
        offers.insert(first);
        offers.close(first.id(), OfferStatus.DECLINED, NOW.plusSeconds(5));
        DispatchOffers.NewOffer second = offer(rideOne, driverTwo, 2, NOW.plusSeconds(40));
        offers.insert(second);

        assertThat(offers.withdrawPendingOfRide(rideOne, NOW.plusSeconds(10)))
                .containsExactly(new DispatchOffers.WithdrawnOffer(second.id(), driverTwo, vehicle));
        assertThat(offers.withdrawPendingOfRide(rideOne, NOW.plusSeconds(11))).isEmpty();

        assertThat(status(first.id())).isEqualTo("DECLINED");
        assertThat(status(second.id())).isEqualTo("WITHDRAWN");
    }

    @Test
    void theNextDueOfferIsTheOldestDeadlineAtOrBeforeNowAndOnlyWhilePending() {
        DispatchOffers.NewOffer later = offer(rideTwo, driverTwo, 1, NOW.plusSeconds(30));
        DispatchOffers.NewOffer earlier = offer(rideOne, driverOne, 1, NOW.plusSeconds(20));
        offers.insert(later);
        offers.insert(earlier);

        assertThat(inTransaction(() -> offers.lockNextDue(NOW.plusSeconds(19)))).isEmpty();
        // L'échéance elle-même est échue.
        Optional<DispatchOffers.DueOffer> atDeadline = inTransaction(() -> offers.lockNextDue(NOW.plusSeconds(20)));
        assertThat(atDeadline).get().extracting(DispatchOffers.DueOffer::id).isEqualTo(earlier.id());
        Optional<DispatchOffers.DueOffer> both = inTransaction(() -> offers.lockNextDue(NOW.plusSeconds(40)));
        assertThat(both).get().extracting(DispatchOffers.DueOffer::id).isEqualTo(earlier.id());

        offers.close(earlier.id(), OfferStatus.EXPIRED, NOW.plusSeconds(41));
        Optional<DispatchOffers.DueOffer> remaining = inTransaction(() -> offers.lockNextDue(NOW.plusSeconds(40)));
        assertThat(remaining).get().extracting(DispatchOffers.DueOffer::id).isEqualTo(later.id());
    }

    /**
     * Deux expirations en même temps : tant qu'une transaction tient la ligne échue, l'autre ne la voit pas (elle ne la
     * traite pas deux fois) ; une fois la première terminée, plus rien n'est échu.
     */
    @Test
    void aDueOfferLockedByOneTransactionIsSkippedByAnotherAndNeverExpiredTwice() throws Exception {
        DispatchOffers.NewOffer written = offer(rideOne, driverOne, 1, NOW.plusSeconds(20));
        offers.insert(written);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> holder = executor.submit(() -> transaction.execute(status -> {
                Optional<DispatchOffers.DueOffer> due = offers.lockNextDue(NOW.plusSeconds(30));
                locked.countDown();
                try {
                    if (!release.await(30, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Le test n'a pas relâché la ligne.");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                return due.isPresent() && offers.close(due.get().id(), OfferStatus.EXPIRED, NOW.plusSeconds(31));
            }));
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

            assertThat(inTransaction(() -> offers.lockNextDue(NOW.plusSeconds(30)))).isEmpty();

            release.countDown();
            assertThat(holder.get(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
        assertThat(inTransaction(() -> offers.lockNextDue(NOW.plusSeconds(30)))).isEmpty();
        assertThat(status(written.id())).isEqualTo("EXPIRED");
    }

    @Test
    void theProposalLockIsHeldUntilTheEndOfTheTransactionAndSerializesTwoTransactions() throws Exception {
        List<String> order = new ArrayList<>();
        CountDownLatch firstHolds = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = executor.submit(() -> transaction.executeWithoutResult(status -> {
                offers.lockProposals();
                firstHolds.countDown();
                try {
                    releaseFirst.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                synchronized (order) {
                    order.add("premier");
                }
            }));
            assertThat(firstHolds.await(30, TimeUnit.SECONDS)).isTrue();
            Future<?> second = executor.submit(() -> transaction.executeWithoutResult(status -> {
                offers.lockProposals();
                synchronized (order) {
                    order.add("second");
                }
            }));
            Thread.sleep(300);
            synchronized (order) {
                assertThat(order).isEmpty();
            }
            releaseFirst.countDown();
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
        }
        assertThat(order).containsExactly("premier", "second");
    }

    @Test
    void theTableCarriesNoCoordinateColumnNorADefault() {
        assertThat(jdbc.queryForList(
                        "SELECT column_name FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'dispatch_offers' AND (udt_name IN ('geography', 'geometry')"
                                + " OR column_default IS NOT NULL)",
                        String.class))
                .isEmpty();
    }

    private <T> T inTransaction(java.util.function.Supplier<T> action) {
        return transaction.execute(status -> action.get());
    }
}
