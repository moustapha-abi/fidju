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
 * Migration V11 (course saisie par l'opérateur) et ses contraintes sur la table {@code rides}, éprouvées en SQL sous
 * le rôle d'exécution {@code fidju_app}, sans passer par le service : la base refuse seule ce que le service refuse.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéros de test
 * ({@code +22170000000x}) et nom inventé.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class OperatorRideSchemaIntegrationTests {

    private static final String PHONE = "+221700000005";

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
    void migrationV11IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '11' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
    }

    @Test
    void anOperatorRideIsAccepted() {
        insert("OPERATEUR", PHONE, "Nom fictif", "wo", UUID.randomUUID(), true, "Indication fictive");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.rides", Integer.class)).isEqualTo(1);
    }

    @Test
    void anOperatorRideHasACustomerPhoneAnEstimateAndADropoff() {
        assertThatThrownBy(() -> insert("OPERATEUR", null, null, null, UUID.randomUUID(), true, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_operator_ck");
        assertThatThrownBy(() -> insert("OPERATEUR", PHONE, null, null, null, true, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_operator_ck");
        assertThatThrownBy(() -> insert("OPERATEUR", PHONE, null, null, UUID.randomUUID(), false, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_operator_ck");
    }

    @Test
    void theCustomerPhoneAndLanguageFollowTheContract() {
        assertThatThrownBy(() -> insert("OPERATEUR", "+33612345678", null, null, UUID.randomUUID(), true, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_customer_phone_ck");
        assertThatThrownBy(() -> insert("OPERATEUR", PHONE, null, "en", UUID.randomUUID(), true, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_customer_language_ck");
    }

    @Test
    void nameLanguageAndNoteComeOnlyWithACustomerPhone() {
        assertThatThrownBy(() -> insert("APP", null, "Nom fictif", null, UUID.randomUUID(), true, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_customer_ck");
        assertThatThrownBy(() -> insert("APP", null, null, "fr", UUID.randomUUID(), true, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_customer_ck");
        assertThatThrownBy(() -> insert("APP", null, null, null, UUID.randomUUID(), true, "Indication fictive"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_customer_ck");
    }

    private void insert(
            String origin, String phone, String name, String language, UUID estimate, boolean dropoff, String note) {
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " customer_name, customer_language, price_estimate_id, driver_note, created_at)"
                        + " VALUES (?, ?, 'RECHERCHE', 2, 2, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " CASE WHEN ? THEN ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography END, ?, 500, 0, 500,"
                        + " 'CASH', ?, ?, ?, ?, ?, now())",
                UUID.randomUUID(),
                origin,
                dropoff,
                fare,
                phone,
                name,
                language,
                estimate,
                note);
    }

    private static JdbcTemplate asMigrationRole() {
        return new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
    }
}
