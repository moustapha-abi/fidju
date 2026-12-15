package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Attribution automatique (L1-DSP-01, partie 4a) de bout en bout dans le cœur, sur la vraie base : l'événement de
 * passage en {@code RECHERCHE} est publié comme le fait le module Courses, l'écouteur lit les vrais paramètres, la vraie
 * disponibilité des chauffeurs (service ouvert, véhicule actif), les vraies positions (PostGIS) et le faux service
 * d'itinéraires, écrit la proposition, la fait expirer par la tâche planifiée et bascule la course chez l'opérateur
 * (transition journalisée, auteur {@code SYSTEM}).
 *
 * <p>Les valeurs de paramètres sont celles du test, pas des valeurs de départ du produit. Le cas « paramètres jamais
 * saisis » est éprouvé par {@link OperatorHandoverRegistryIntegrationTests}, qui part d'une base sans paramètres.
 * Positions fictives autour du point 0,1 ; 0,2 (le départ de {@link RegistryTestRides}).
 *
 * <p>Tâche d'expiration à 200 ms pour ce test seulement (les autres classes la coupent, application.yml de test) : le
 * contexte est fermé après la classe ({@code @DirtiesContext}), pour que sa tâche ne clôture plus les propositions
 * échues des classes suivantes sur la base partagée (#650).
 */
@SpringBootTest(properties = "fidju.dispatch.offer-expiry.interval=200ms")
@Import(TestDatabaseConfiguration.class)
@DirtiesContext
class AutomaticAttributionIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private RegistryTestRides rides;
    private final List<UUID> createdRides = new ArrayList<>();
    private final List<UUID> vehicles = new ArrayList<>();
    private final List<UUID> shifts = new ArrayList<>();

    @BeforeEach
    void settingsAndOneDriverNearTheDeparture() {
        rides = new RegistryTestRides(jdbc, publisher, transactionManager);
        rides.emptyRegistry();
        TestDatabase.owner().update("DELETE FROM fidju.dispatch_settings");
        // Rayon de 1 500 m, délai de 1 s (le plus court admis), 2 tentatives.
        TestDatabase.owner().update("INSERT INTO fidju.dispatch_settings (id, search_radius_meters,"
                + " offer_timeout_seconds, max_attempts, updated_by_user_id, updated_at)"
                + " VALUES (1, 1500, 1, 2, ?, now())", UUID.randomUUID());
    }

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM fidju.dispatch_offers");
        createdRides.forEach(rides::delete);
        for (UUID vehicle : vehicles) {
            jdbc.update("DELETE FROM fidju.vehicle_positions WHERE vehicle_id = ?", vehicle);
        }
        shifts.forEach(shift -> jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shift));
        vehicles.forEach(vehicle -> jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle));
        TestDatabase.owner().update("DELETE FROM fidju.dispatch_settings");
    }

    private UUID searchingRide() {
        UUID ride = rides.insertSearchingRide();
        createdRides.add(ride);
        return ride;
    }

    /** Chauffeur en service sur un véhicule actif, dont la dernière position en service est à la latitude donnée. */
    private UUID driverAt(double lat, String plate) {
        UUID driver = UUID.randomUUID();
        UUID vehicle = UUID.randomUUID();
        UUID shift = UUID.randomUUID();
        vehicles.add(vehicle);
        shifts.add(shift);
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status,"
                + " created_at) VALUES (?, ?, 'Bajaj', 3, 0, 'ACTIVE', now())", vehicle, plate);
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', now(), 0)", shift, driver, vehicle);
        jdbc.update("INSERT INTO fidju.vehicle_positions (vehicle_id, source, recorded_at, received_at, point,"
                + " on_duty, shift_id) VALUES (?, 'TABLET', now(), now(),"
                + " ST_SetSRID(ST_MakePoint(0.2, ?), 4326)::geography, true, ?)", vehicle, lat, shift);
        return driver;
    }

    private List<Map<String, Object>> offersOf(UUID ride) {
        return jdbc.queryForList(
                "SELECT driver_id, attempt, status, pickup_eta_seconds, expires_at > offered_at AS later"
                        + " FROM fidju.dispatch_offers WHERE ride_id = ? ORDER BY attempt",
                ride);
    }

    /** Délai de réponse long : la proposition n'expire pas pendant le test. */
    private static void longTimeout() {
        TestDatabase.owner().update("UPDATE fidju.dispatch_settings SET offer_timeout_seconds = 3600");
    }

    private void enterSearch(UUID ride) {
        rides.publishSearchStarted(ride);
    }

    @Test
    void aRideEnteringTheSearchIsOfferedToTheNearestDriverThenExpiresAndGoesToTheOperatorForLackOfCandidate() {
        UUID driver = driverAt(0.1005, "ZG-AA-1");
        UUID ride = searchingRide();

        enterSearch(ride);

        await().atMost(WAIT).untilAsserted(() -> assertThat(offersOf(ride)).hasSize(1));
        Map<String, Object> offer = offersOf(ride).get(0);
        assertThat(offer.get("driver_id")).isEqualTo(driver);
        assertThat(offer.get("attempt")).isEqualTo(1);
        assertThat(offer.get("later")).isEqualTo(true);
        // Le faux service d'itinéraires donne un temps d'arrivée à partir de la distance : positif.
        assertThat((Integer) offer.get("pickup_eta_seconds")).isPositive();

        // Sans réponse dans le délai de 1 s : la proposition expire, il n'y a pas d'autre candidat, bascule chez
        // l'opérateur.
        await().atMost(WAIT).untilAsserted(() -> assertThat(rides.status(ride)).isEqualTo("DISPATCH_OPERATEUR"));
        assertThat(offersOf(ride)).hasSize(1);
        assertThat(offersOf(ride).get(0).get("status")).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject(
                        "SELECT actor_role FROM fidju.ride_events WHERE ride_id = ? AND to_status = 'DISPATCH_OPERATEUR'",
                        String.class, ride))
                .isEqualTo("SYSTEM");
    }

    @Test
    void withoutAnyAvailableDriverInTheRadiusTheRideGoesToTheOperatorAtOnce() {
        // Un chauffeur à environ 22 km du départ : hors du rayon de 1 500 m.
        driverAt(0.3, "ZG-AA-2");
        UUID ride = searchingRide();

        enterSearch(ride);

        await().atMost(WAIT).untilAsserted(() -> assertThat(rides.status(ride)).isEqualTo("DISPATCH_OPERATEUR"));
        assertThat(offersOf(ride)).isEmpty();
    }

    @Test
    void aDriverWithAPendingOfferIsNotProposedASecondRideAtTheSameTime() {
        longTimeout();
        driverAt(0.1005, "ZG-AA-3");
        UUID first = searchingRide();
        UUID second = searchingRide();

        enterSearch(first);
        await().atMost(WAIT).untilAsserted(() -> assertThat(offersOf(first)).hasSize(1));
        enterSearch(second);

        await().atMost(WAIT).untilAsserted(() -> assertThat(rides.status(second)).isEqualTo("DISPATCH_OPERATEUR"));
        assertThat(offersOf(second)).isEmpty();
    }

    @Test
    void whenTheRideIsCancelledItsPendingOfferIsWithdrawn() {
        longTimeout();
        driverAt(0.1005, "ZG-AA-4");
        UUID ride = searchingRide();
        enterSearch(ride);
        await().atMost(WAIT).untilAsserted(() -> assertThat(offersOf(ride)).hasSize(1));

        // Le module Courses publie la transition ; l'écouteur du module Attribution ne lit que l'événement (la ligne de la
        // course, qui porte les colonnes d'annulation, n'est pas utile ici).
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishEvent(
                new RideStatusChanged(ride, 3L, 3L, RideOrigin.OPERATEUR, RideStatus.RECHERCHE, RideStatus.ANNULEE,
                        null, null, null, null, null, Instant.now())));

        await().atMost(WAIT).untilAsserted(() -> assertThat(offersOf(ride).get(0).get("status")).isEqualTo("WITHDRAWN"));
        assertThat(offersOf(ride)).hasSize(1);
    }
}
