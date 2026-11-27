package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.driver.DriverRatingProvider;
import sn.fidju.driver.DriverRatingProvider.RatingTotals;

/**
 * SPI {@link DriverRatingProvider} implémentée par le module {@code safety} (ADR 0033, L1-SAF-02), sur la vraie base
 * PostgreSQL (Testcontainers) et sous le rôle d'exécution {@code fidju_app} : nombre et somme des notes reçues des
 * passagers dans la fenêtre {@code [début, fin[}, rien d'autre.
 *
 * <p><strong>Données de test fictives</strong> : identifiants aléatoires.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class DriverRatingTotalsIntegrationTests {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    @Autowired
    private DriverRatingProvider provider;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID ride;
    private UUID driver;

    @BeforeEach
    void aFinishedRide() {
        jdbc.update("DELETE FROM fidju.ratings");
        ride = UUID.randomUUID();
        driver = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        // Course terminée sans chauffeur ni véhicule rattachés : seule la clé étrangère des notes en a besoin.
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " customer_name, customer_language, price_estimate_id, created_at)"
                        + " VALUES (?, 'OPERATEUR', 'TERMINEE', 1, 1,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '+221700000010', 'Client Fictif', 'fr', ?, now())",
                ride,
                fare,
                UUID.randomUUID());
    }

    @AfterEach
    void leaveNothing() {
        jdbc.update("DELETE FROM fidju.ratings");
        jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
    }

    @Test
    void noRatingGivesZeroAndZero() {
        assertThat(provider.totals(driver, T0, T0.plusSeconds(3600))).isEqualTo(new RatingTotals(0, 0));
    }

    @Test
    void theWindowIsHalfOpenFromIncludedToExcluded() {
        insert(driver, "PASSENGER", 5, T0.minusMillis(1)); // avant : exclue
        insert(driver, "PASSENGER", 4, T0); // début inclus
        insert(driver, "PASSENGER", 3, T0.plusSeconds(10));
        insert(driver, "PASSENGER", 1, T0.plusSeconds(60)); // fin exclue

        assertThat(provider.totals(driver, T0, T0.plusSeconds(60))).isEqualTo(new RatingTotals(2, 7));
        assertThat(provider.totals(driver, T0, T0.plusSeconds(60).plusMillis(1))).isEqualTo(new RatingTotals(3, 8));
    }

    @Test
    void onlyTheRatingsGivenByPassengersToThatDriverCount() {
        UUID other = UUID.randomUUID();
        insert(driver, "PASSENGER", 5, T0.plusSeconds(1));
        // Notes du chauffeur vers un passager : jamais comptées dans la note d'un chauffeur.
        insert(driver, "DRIVER", 1, T0.plusSeconds(2));
        // Note donnée à un autre chauffeur.
        insert(other, "PASSENGER", 1, T0.plusSeconds(3));

        assertThat(provider.totals(driver, T0, T0.plusSeconds(60))).isEqualTo(new RatingTotals(1, 5));
        assertThat(provider.totals(other, T0, T0.plusSeconds(60))).isEqualTo(new RatingTotals(1, 1));
    }

    private void insert(UUID target, String raterRole, int score, Instant createdAt) {
        jdbc.update(
                "INSERT INTO fidju.ratings (id, ride_id, rater_user_id, rater_role, target_user_id, score, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?::timestamptz)",
                UUID.randomUUID(),
                ride,
                UUID.randomUUID(),
                raterRole,
                target,
                score,
                createdAt.toString());
    }
}
