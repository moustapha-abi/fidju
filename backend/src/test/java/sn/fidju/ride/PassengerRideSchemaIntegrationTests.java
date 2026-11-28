package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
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
 * Migration V39 (compte du passager sur la course, L1-RID-01) et ses contraintes sur la table {@code rides}, éprouvées
 * en SQL sous le rôle d'exécution {@code fidju_app}, sans passer par le service : la base refuse seule ce que le
 * service refuse.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, identifiants tirés au hasard.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class PassengerRideSchemaIntegrationTests {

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
    void migrationV39IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '39' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
    }

    @Test
    void thePassengerColumnIsAnOptionalUuid() {
        assertThat(jdbc.queryForObject(
                        "SELECT data_type || '/' || is_nullable FROM information_schema.columns"
                                + " WHERE table_schema = 'fidju' AND table_name = 'rides' AND column_name = 'passenger_id'",
                        String.class))
                .isEqualTo("uuid/YES");
    }

    @Test
    void anAppRideHasAPassengerAccount() {
        UUID passenger = UUID.randomUUID();
        insert("APP", passenger);
        assertThat(jdbc.queryForObject(
                        "SELECT passenger_id FROM fidju.rides WHERE origin = 'APP'", UUID.class))
                .isEqualTo(passenger);

        assertThatThrownBy(() -> insert("APP", null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rides_passenger_app_ck");
    }

    /** Les autres origines n'ont pas de compte passager : la colonne reste facultative pour elles. */
    @Test
    void anOperatorRideHasNoPassengerAccountRequired() {
        insert("OPERATEUR", null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.rides", Integer.class)).isEqualTo(1);
    }

    @Test
    void theRidesOfAPassengerAreIndexedByCreationTime() {
        List<String> definitions = jdbc.queryForList(
                "SELECT indexdef FROM pg_indexes WHERE schemaname = 'fidju' AND tablename = 'rides'"
                        + " AND indexname = 'rides_passenger_created_at_idx'",
                String.class);

        assertThat(definitions).hasSize(1);
        assertThat(definitions.get(0))
                .contains("passenger_id, created_at DESC, id DESC")
                .contains("WHERE (passenger_id IS NOT NULL)");
    }

    /** L'anonymisation ne cite pas la colonne : ni la contrainte ni la garde ne l'effacent ni ne la figent. */
    @Test
    void theAnonymizationConstraintAndGuardDoNotMentionThePassenger() {
        assertThat(jdbc.queryForObject(
                        "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'rides_anonymized_ck'",
                        String.class))
                .doesNotContain("passenger_id");
        assertThat(jdbc.queryForObject(
                        "SELECT prosrc FROM pg_proc WHERE proname = 'rides_anonymized_guard'", String.class))
                .doesNotContain("passenger_id");
    }

    private void insert(String origin, UUID passenger) {
        boolean operator = origin.equals("OPERATEUR");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " price_estimate_id, passenger_id, created_at)"
                        + " VALUES (?, ?, 'RECHERCHE', 2, 2, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, ?,"
                        + " now())",
                UUID.randomUUID(),
                origin,
                fare,
                operator ? "+221700000008" : null,
                UUID.randomUUID(),
                passenger);
    }

    private static JdbcTemplate asMigrationRole() {
        return new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
    }
}
