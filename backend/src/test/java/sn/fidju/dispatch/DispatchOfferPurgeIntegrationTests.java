package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Conservation de {@code dispatch_offers} (décision du product owner titulaire du 21 novembre 2026, Q3 = A, PR #364),
 * sur la vraie base PostgreSQL et sous le rôle d'exécution {@code fidju_app} : une proposition close depuis plus de
 * 3 mois est supprimée, une proposition close plus récemment est gardée, la limite exacte est gardée, une proposition
 * en attente n'est jamais supprimée, même très ancienne.
 */
@SpringBootTest(properties = "fidju.dispatch.offer-expiry.interval=1h")
@Import(TestDatabaseConfiguration.class)
class DispatchOfferPurgeIntegrationTests {

    /**
     * Dans un futur lointain : les contextes Spring des autres classes de test restent vivants dans la même machine
     * virtuelle, sur la même base, avec leur tâche d'expiration et leur purge ; aucune proposition de ce test ne doit
     * leur paraître échue ni ancienne, et aucune ligne de leurs tests ne doit être antérieure à la limite d'ici.
     */
    private static final Instant NOW = Instant.parse("2099-01-01T10:00:00Z");

    /** NOW moins 3 mois. */
    private static final Instant CUTOFF = Instant.parse("2098-10-01T10:00:00Z");

    @Autowired
    private DispatchOfferPurge runningPurge;

    @Autowired
    private DispatchOfferRetentionProperties properties;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private RegistryTestRides rides;
    private UUID ride;
    private UUID otherRide;
    private UUID vehicle;
    private UUID shift;

    @BeforeEach
    void rowsToReferTo() {
        rides = new RegistryTestRides(jdbc, publisher, transactionManager);
        ride = rides.insertSearchingRide();
        otherRide = rides.insertSearchingRide();
        vehicle = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, 'ZG-DSP-9', 'Bajaj', 3, 0, 'ACTIVE', now())", vehicle);
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", shift, UUID.randomUUID(), vehicle);
    }

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM fidju.dispatch_offers WHERE vehicle_id = ?", vehicle);
        rides.delete(ride);
        rides.delete(otherRide);
        jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shift);
        jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle);
    }

    @Test
    void theDefaultRetentionIsThreeMonthsAndTheTaskRunsUnderTheAppRole() {
        assertThat(properties.retention()).isEqualTo(java.time.Period.ofMonths(3));
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("fidju_app");
        assertThat(runningPurge.cutoff(NOW)).isEqualTo(CUTOFF);
    }

    @Test
    void closedOffersOlderThanThreeMonthsAreDeletedAndTheOthersKept() {
        UUID closedLongAgo = insertClosed(ride, 1, "EXPIRED", CUTOFF.minusSeconds(1));
        UUID closedVeryLongAgo = insertClosed(ride, 2, "WITHDRAWN", Instant.parse("2098-01-01T00:00:00Z"));
        UUID closedAtTheLimit = insertClosed(ride, 3, "DECLINED", CUTOFF);
        UUID closedRecently = insertClosed(ride, 4, "ACCEPTED", Instant.parse("2098-12-01T00:00:00Z"));
        UUID pendingForAges = insertPending(otherRide, 1, Instant.parse("2000-01-01T00:00:00Z"));

        assertThat(purgeAt(NOW)).isEqualTo(2);

        assertThat(remaining())
                .containsExactlyInAnyOrder(closedAtTheLimit, closedRecently, pendingForAges)
                .doesNotContain(closedLongAgo, closedVeryLongAgo);
        // Rien de plus à supprimer : la purge rejouée ne change rien.
        assertThat(purgeAt(NOW)).isZero();
        assertThat(remaining()).hasSize(3);
    }

    @Test
    void anOfferClosedOneMicrosecondBeforeTheLimitIsDeletedAndOneAtTheLimitIsKept() {
        UUID justBefore = insertClosed(ride, 1, "DECLINED", CUTOFF.minusNanos(1_000));
        UUID exactly = insertClosed(ride, 2, "EXPIRED", CUTOFF);
        UUID justAfter = insertClosed(ride, 3, "EXPIRED", CUTOFF.plusNanos(1_000));

        assertThat(purgeAt(NOW)).isEqualTo(1);

        assertThat(remaining()).containsExactlyInAnyOrder(exactly, justAfter).doesNotContain(justBefore);
    }

    @Test
    void aPendingOfferIsNeverDeletedWhateverItsAge() {
        UUID pending = insertPending(ride, 1, Instant.parse("1999-01-01T00:00:00Z"));

        assertThat(purgeAt(NOW)).isZero();
        assertThat(purgeAt(Instant.parse("2150-01-01T00:00:00Z"))).isZero();

        assertThat(remaining()).containsExactly(pending);
    }

    @Test
    void theScheduledTaskKeepsRecentOffers() {
        // La tâche déployée (horloge du cœur, 2026 ou plus) ne touche ni les lignes de ce test ni les propositions
        // closes récentes.
        UUID recent = insertClosed(ride, 1, "EXPIRED", Instant.parse("2098-12-31T00:00:00Z"));

        runningPurge.purgeOnSchedule();

        assertThat(remaining()).containsExactly(recent);
    }

    private int purgeAt(Instant now) {
        return new DispatchOfferPurge(namedJdbc, properties, Clock.fixed(now, ZoneOffset.UTC)).purge();
    }

    private List<UUID> remaining() {
        return jdbc.queryForList("SELECT id FROM fidju.dispatch_offers WHERE vehicle_id = ?", UUID.class, vehicle);
    }

    /** Proposition en attente : pas d'heure de clôture ; l'échéance est dans un futur lointain (jamais échue). */
    private UUID insertPending(UUID rideId, int attempt, Instant offeredAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.dispatch_offers (id, ride_id, driver_id, vehicle_id, shift_id, attempt, status,"
                        + " pickup_eta_seconds, pickup_distance_meters, offered_at, expires_at, closed_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 'PENDING', 120, 600, ?, ?, NULL)",
                id,
                rideId,
                UUID.randomUUID(),
                vehicle,
                shift,
                attempt,
                Timestamp.from(offeredAt),
                Timestamp.from(Instant.parse("2199-01-01T00:00:00Z")));
        return id;
    }

    private UUID insertClosed(UUID rideId, int attempt, String status, Instant closedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.dispatch_offers (id, ride_id, driver_id, vehicle_id, shift_id, attempt, status,"
                        + " pickup_eta_seconds, pickup_distance_meters, offered_at, expires_at, closed_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, 120, 600, ?, ?, ?)",
                id,
                rideId,
                UUID.randomUUID(),
                vehicle,
                shift,
                attempt,
                status,
                Timestamp.from(closedAt.minusSeconds(30)),
                Timestamp.from(closedAt.minusSeconds(10)),
                Timestamp.from(closedAt));
        return id;
    }
}
