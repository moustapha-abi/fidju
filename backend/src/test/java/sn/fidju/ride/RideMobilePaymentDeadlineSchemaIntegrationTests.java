package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Migration V43 (échéance du paiement mobile, L1-PAY-02, partie 4) et sa contrainte sur la table {@code rides},
 * éprouvées en SQL sous le rôle d'exécution {@code fidju_app}, sans passer par le service : la base refuse seule ce que
 * le service refuse.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, identifiants tirés au hasard.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class RideMobilePaymentDeadlineSchemaIntegrationTests {

    @Autowired
    private JdbcTemplate jdbc;

    private UUID fare;

    @BeforeEach
    void noRide() {
        emptyRideTables();
        fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
    }

    @AfterEach
    void leaveNoRide() {
        emptyRideTables();
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
    }

    @Test
    void migrationV43IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '43' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
    }

    @Test
    void theDeadlineColumnIsAnOptionalInstantWithNoDefault() {
        assertThat(jdbc.queryForObject(
                        "SELECT data_type || '/' || is_nullable || '/' || coalesce(column_default, 'aucun')"
                                + " FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'rides' AND column_name = 'mobile_payment_deadline_at'",
                        String.class))
                .isEqualTo("timestamp with time zone/YES/aucun");
    }

    @Test
    void aCompletedMobileRideMayHaveADeadline() {
        insert("TERMINEE", "WAVE", true);
        insert("TERMINEE", "ORANGE_MONEY", true);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.rides WHERE mobile_payment_deadline_at IS NOT NULL", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void aRideWithoutDeadlineIsAccepted() {
        insert("TERMINEE", "WAVE", false);
        insert("TERMINEE", "CASH", false);
        insert("RECHERCHE", "WAVE", false);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.rides", Integer.class)).isEqualTo(3);
    }

    @Test
    void aCashRideNeverHasADeadline() {
        assertThatThrownBy(() -> insert("TERMINEE", "CASH", true))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_mobile_payment_deadline_ck");
    }

    @Test
    void aRideNotYetCompletedNeverHasADeadline() {
        assertThatThrownBy(() -> insert("RECHERCHE", "WAVE", true))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_mobile_payment_deadline_ck");
    }

    @Test
    void aRideWithNothingDueNeverHasADeadline() {
        assertThatThrownBy(() -> insert("TERMINEE", "WAVE", true, 0L))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_mobile_payment_deadline_ck");
        insert("TERMINEE", "WAVE", false, 0L);
    }

    private void insert(String status, String method, boolean withDeadline) {
        insert(status, method, withDeadline, 500L);
    }

    private void insert(String status, String method, boolean withDeadline, long amountDue) {
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " price_estimate_id, created_at, mobile_payment_deadline_at)"
                        + " VALUES (?, 'OPERATEUR', ?, 2, 2, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, ?, ?, ?, '+221700000009',"
                        + " ?, now(), CASE WHEN ? THEN now() + interval '5 minutes' END)",
                UUID.randomUUID(),
                status,
                fare,
                500L - amountDue,
                amountDue,
                method,
                UUID.randomUUID(),
                withDeadline);
    }

    private static JdbcTemplate asMigrationRole() {
        return new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
    }
}
