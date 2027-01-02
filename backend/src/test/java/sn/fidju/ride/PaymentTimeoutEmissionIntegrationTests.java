package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.RealtimeMessage;

/**
 * Émission de {@code PAYMENT_TIMEOUT} (L1-PAY-02, partie 5) sur la vraie base : courses semées en SQL, tâche planifiée
 * jouée à la main (pause d'une heure : la tâche du contexte ne tourne pas pendant le test), messages relevés sur le
 * courtier du contexte. Les échéances sont posées en SQL : le produit ne fixe aucun délai.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires, identifiants tirés au hasard.
 */
@SpringBootTest(properties = "fidju.ride.payment-timeout.interval=1h")
@Import(TestDatabaseConfiguration.class)
class PaymentTimeoutEmissionIntegrationTests {

    private static final String FLEET_RIDES = "/topic/fleet/rides";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentTimeoutSchedule schedule;

    @Autowired
    private RideRepository rides;

    @Autowired
    private RideRealtimeMessages messages;

    @Autowired
    private LastPaymentStatuses lastStatuses;

    @Autowired
    private RidePaymentUpdates paymentUpdates;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    private SimpMessagingTemplate broker;

    private UUID fare;

    @BeforeEach
    void noRide() {
        emptyRideTables();
        fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        clearInvocations(broker);
    }

    @AfterEach
    void leaveNoRide() {
        emptyRideTables();
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
    }

    @Test
    void aReachedDeadlineEmitsOneMessageOnBothDestinationsAndLeavesTheRideUntouched() {
        UUID ride = insert("WAVE", "TERMINEE", "-1 minute");
        Map<String, Object> before = jdbc.queryForMap(
                "SELECT status, version, revision, mobile_payment_deadline_at FROM fidju.rides WHERE id = ?", ride);

        assertThat(schedule.emitDue()).isEqualTo(1);

        RealtimeMessage onFleet = single(FLEET_RIDES, ride);
        RealtimeMessage onStatus = single("/topic/rides/" + ride + "/status", ride);
        assertThat(onStatus).isEqualTo(onFleet);
        assertThat(onFleet.type()).isEqualTo("PAYMENT_TIMEOUT");
        RideRealtimeMessages.PaymentTimeoutData data = (RideRealtimeMessages.PaymentTimeoutData) onFleet.data();
        assertThat(data.rideId()).isEqualTo(ride);
        assertThat(data.revision()).isEqualTo(2L);
        assertThat(data.ride().revision()).isEqualTo(2L);
        assertThat(data.paymentMethod()).isEqualTo("WAVE");
        assertThat(data.amountDueXof()).isEqualTo(500L);
        assertThat(data.deadlineAt()).isNotNull();
        assertThat(data.lastPaymentStatus()).isNull();
        assertThat(jdbc.queryForMap(
                        "SELECT status, version, revision, mobile_payment_deadline_at FROM fidju.rides WHERE id = ?",
                        ride))
                .isEqualTo(before);
        assertThat(markers(ride)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events WHERE ride_id = ?", Integer.class, ride))
                .isZero();
    }

    @Test
    void theLastPaymentStatusIsTheLastAttemptStatus() {
        UUID ride = insert("ORANGE_MONEY", "TERMINEE", "-1 minute");
        insertPayment(ride, "ORANGE_MONEY", "FAILED");

        assertThat(schedule.emitDue()).isEqualTo(1);

        RideRealtimeMessages.PaymentTimeoutData data =
                (RideRealtimeMessages.PaymentTimeoutData) single(FLEET_RIDES, ride).data();
        assertThat(data.lastPaymentStatus()).isEqualTo("FAILED");
        assertThat(data.paymentMethod()).isEqualTo("ORANGE_MONEY");
    }

    @Test
    void theMessageIsEmittedOnceAcrossTwoPasses() {
        UUID ride = insert("WAVE", "TERMINEE", "-1 minute");

        assertThat(schedule.emitDue()).isEqualTo(1);
        assertThat(schedule.emitDue()).isZero();

        single(FLEET_RIDES, ride);
        assertThat(markers(ride)).isEqualTo(1);
    }

    @Test
    void aDeadlineNotYetReachedEmitsNothingThenEmitsWhenItIs() {
        UUID ride = insert("WAVE", "TERMINEE", "+1 hour");

        assertThat(schedule.emitDue()).isZero();
        verify(broker, never()).convertAndSend(eq(FLEET_RIDES), any(Object.class), anyMap());

        jdbc.update("UPDATE fidju.rides SET mobile_payment_deadline_at = now() - interval '1 second' WHERE id = ?", ride);
        assertThat(schedule.emitDue()).isEqualTo(1);
        single(FLEET_RIDES, ride);
    }

    @Test
    void aRideWithoutDeadlineEmitsNothing() {
        insert("WAVE", "TERMINEE", null);
        insert("CASH", "TERMINEE", null);

        assertThat(schedule.emitDue()).isZero();

        verify(broker, never()).convertAndSend(eq(FLEET_RIDES), any(Object.class), anyMap());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_payment_timeouts", Integer.class)).isZero();
    }

    @Test
    void aRidePaidBeforeThePassEmitsNothing() {
        UUID ride = insert("WAVE", "TERMINEE", "-1 minute");
        pay(ride);
        clearInvocations(broker);

        assertThat(schedule.emitDue()).isZero();

        verify(broker, never()).convertAndSend(eq("/topic/rides/" + ride + "/status"), any(Object.class), anyMap());
        assertThat(markers(ride)).isZero();
    }

    /** Une course verrouillée par un paiement en cours est sautée, puis plus jamais sélectionnée une fois payée. */
    @Test
    void aRideLockedByAPaymentInProgressIsSkipped() throws Exception {
        UUID ride = insert("WAVE", "TERMINEE", "-1 minute");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        CyclicBarrier locked = new CyclicBarrier(2);
        CyclicBarrier release = new CyclicBarrier(2);
        try {
            Future<?> payer = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                paymentUpdates.lockForPayment(ride).orElseThrow();
                await(locked);
                await(release);
                pay(ride);
            }));
            locked.await();

            assertThat(schedule.emitDue()).isZero();

            release.await();
            payer.get();
        } finally {
            pool.shutdownNow();
        }
        clearInvocations(broker);
        assertThat(schedule.emitDue()).isZero();
        assertThat(markers(ride)).isZero();
    }

    @Test
    void severalConcurrentPassesEmitEachRideExactlyOnce() throws Exception {
        List<UUID> due = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            due.add(insert(i % 2 == 0 ? "WAVE" : "ORANGE_MONEY", "TERMINEE", "-" + (i + 1) + " minutes"));
        }
        int instances = 4;
        ExecutorService pool = Executors.newFixedThreadPool(instances);
        CyclicBarrier start = new CyclicBarrier(instances);
        try {
            List<Future<Integer>> passes = new ArrayList<>();
            for (int i = 0; i < instances; i++) {
                // Autant d'« instances » que de fils : chacune a sa propre tâche, sur la même base.
                PaymentTimeoutSchedule instance = newInstance();
                passes.add(pool.submit(() -> {
                    await(start);
                    return instance.emitDue();
                }));
            }
            int handled = 0;
            for (Future<Integer> pass : passes) {
                handled += pass.get();
            }
            // Le traitement d'une course déjà marquée par une autre instance compte aussi : au moins une par course.
            assertThat(handled).isGreaterThanOrEqualTo(due.size());
        } finally {
            pool.shutdownNow();
        }

        for (UUID ride : due) {
            single(FLEET_RIDES, ride);
            single("/topic/rides/" + ride + "/status", ride);
            assertThat(markers(ride)).isEqualTo(1);
        }
        verify(broker, times(due.size())).convertAndSend(eq(FLEET_RIDES), any(Object.class), anyMap());
    }

    @Test
    void theMarkerIsPlacedOnlyOnce() {
        UUID ride = insert("WAVE", "TERMINEE", "-1 minute");
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        Boolean first = transaction.execute(status -> rides.markPaymentTimeoutEmitted(ride, Instant.now()));
        Boolean second = transaction.execute(status -> rides.markPaymentTimeoutEmitted(ride, Instant.now()));

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(markers(ride)).isEqualTo(1);
    }

    /** Redémarrage : le marqueur est en base, une nouvelle instance n'émet pas de doublon mais reprend les échéances restées sans message. */
    @Test
    void aRestartDoesNotRepeatAnEmittedMessageAndPicksUpTheOnesMissed() {
        UUID emitted = insert("WAVE", "TERMINEE", "-2 minutes");
        assertThat(schedule.emitDue()).isEqualTo(1);
        single(FLEET_RIDES, emitted);

        // Le cœur est arrêté : une échéance est atteinte pendant l'arrêt.
        UUID missed = insert("ORANGE_MONEY", "TERMINEE", "-1 minute");
        clearInvocations(broker);

        PaymentTimeoutSchedule restarted = newInstance();
        assertThat(restarted.emitDue()).isEqualTo(1);
        assertThat(restarted.emitDue()).isZero();

        single(FLEET_RIDES, missed);
        verify(broker, times(1)).convertAndSend(eq(FLEET_RIDES), any(Object.class), anyMap());
        assertThat(markers(emitted)).isEqualTo(1);
        assertThat(markers(missed)).isEqualTo(1);
    }

    /** Défense en profondeur (afterMigrate.sql) : le rôle d'exécution lit et écrit un marqueur, jamais plus. */
    @Test
    void theRuntimeRoleMayOnlyReadAndInsertMarkers() {
        for (String kept : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.ride_payment_timeouts', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.ride_payment_timeouts', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
    }

    /** La suppression de la course supprime le marqueur sans droit DELETE : la clé étrangère s'exécute sous le propriétaire. */
    @Test
    void theMarkerFollowsTheRide() {
        UUID ride = insert("WAVE", "TERMINEE", "-1 minute");
        schedule.emitDue();

        jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_payment_timeouts", Integer.class)).isZero();
    }

    /** Passage à {@code PAYEE} tel que l'écrit un paiement réussi (V21), sans passer par le module {@code payment}. */
    private void pay(UUID ride) {
        jdbc.update(
                "UPDATE fidju.rides SET status = 'PAYEE', version = version + 1, revision = revision + 1,"
                        + " final_price_xof = 500, paid_at = now(), payment_status = 'SUCCEEDED' WHERE id = ?",
                ride);
    }

    private PaymentTimeoutSchedule newInstance() {
        return new PaymentTimeoutSchedule(
                new PaymentTimeoutEmission(rides, messages, lastStatuses, Clock.systemUTC()),
                transactionManager,
                new PaymentTimeoutScheduleProperties(Duration.ofHours(1)));
    }

    /** Le seul message {@code PAYMENT_TIMEOUT} envoyé sur la destination pour la course. */
    private RealtimeMessage single(String destination, UUID ride) {
        ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
        verify(broker, org.mockito.Mockito.atLeast(0)).convertAndSend(eq(destination), sent.capture(), anyMap());
        List<RealtimeMessage> forRide = sent.getAllValues().stream()
                .map(RealtimeMessage.class::cast)
                .filter(message -> message.data() instanceof RideRealtimeMessages.PaymentTimeoutData data
                        && data.rideId().equals(ride))
                .toList();
        assertThat(forRide).hasSize(1);
        return forRide.get(0);
    }

    private int markers(UUID ride) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.ride_payment_timeouts WHERE ride_id = ?", Integer.class, ride);
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void insertPayment(UUID ride, String method, String status) {
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, method, status, revision, amount_xof, announced_price_xof,"
                        + " amount_due_xof, created_at, failure_reason) VALUES (?, ?, ?, ?, 1, 0, 500, 500, now(), ?)",
                UUID.randomUUID(),
                ride,
                method,
                status,
                "FAILED".equals(status) ? "PROVIDER_ERROR" : null);
    }

    /** Course de 500 XOF dus ; {@code deadline} est un intervalle SQL depuis maintenant, ou {@code null} sans échéance. */
    private UUID insert(String method, String status, String deadline) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " price_estimate_id, created_at, mobile_payment_deadline_at)"
                        + " VALUES (?, 'OPERATEUR', ?, 2, 2, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, ?, '+221700000009',"
                        + " ?, now() - interval '1 hour', CASE WHEN ?::text IS NULL THEN NULL"
                        + " ELSE now() + ?::text::interval END)",
                id,
                status,
                fare,
                method,
                UUID.randomUUID(),
                deadline,
                deadline);
        return id;
    }
}
