package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Migration V13 (annulation d'une course) et ses contraintes sur la table {@code rides}, éprouvées en SQL sous le rôle
 * d'exécution {@code fidju_app}, sans passer par le service : la base refuse seule ce que le service refuse.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, motif inventé, identifiants
 * tirés au hasard.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class RideCancellationSchemaIntegrationTests {

    private static final String REASON = "Motif fictif";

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
    void migrationV13IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '13' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
    }

    @Test
    void aCompleteCancellationOfACancelledRideIsAccepted() {
        insert("ANNULEE", true, "OPERATOR", REASON, "RECHERCHE");
        insert("ANNULEE", true, "DRIVER", "é".repeat(500), "SUR_PLACE");
        insert("RECHERCHE", false, null, null, null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.rides", Integer.class)).isEqualTo(3);
    }

    @Test
    void aCancelledRideHasItsWholeCancellation() {
        assertRefused(() -> insert("ANNULEE", false, null, null, null), "rides_cancellation_ck");
        assertRefused(() -> insert("ANNULEE", false, "OPERATOR", REASON, "RECHERCHE"), "rides_cancellation_ck");
        assertRefused(() -> insert("ANNULEE", true, null, REASON, "RECHERCHE"), "rides_cancellation_ck");
        assertRefused(() -> insert("ANNULEE", true, "OPERATOR", null, "RECHERCHE"), "rides_cancellation_ck");
        assertRefused(() -> insert("ANNULEE", true, "OPERATOR", REASON, null), "rides_cancellation_ck");
    }

    @Test
    void aRideThatIsNotCancelledHasNoCancellation() {
        assertRefused(() -> insert("RECHERCHE", true, "OPERATOR", REASON, "RECHERCHE"), "rides_cancellation_ck");
        assertRefused(() -> insert("RECHERCHE", false, null, REASON, null), "rides_cancellation_ck");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET", "SYSTEM"})
    void onlyThePassengerTheDriverOrTheOperatorCancel(String role) {
        assertRefused(() -> insert("ANNULEE", true, role, REASON, "RECHERCHE"), "rides_cancelled_by_role_ck");
    }

    @ParameterizedTest
    @ValueSource(strings = {"EN_COURSE", "TERMINEE", "PAYEE", "ANNULEE"})
    void onlyARideNotYetTakenInChargeIsCancelled(String from) {
        assertRefused(() -> insert("ANNULEE", true, "OPERATOR", REASON, from), "rides_cancelled_from_status_ck");
    }

    @Test
    void theReasonHasFrom1To500Characters() {
        assertRefused(() -> insert("ANNULEE", true, "OPERATOR", "", "RECHERCHE"), "rides_cancellation_reason_ck");
        assertThatThrownBy(() -> insert("ANNULEE", true, "OPERATOR", "m".repeat(501), "RECHERCHE"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("500");
    }

    /**
     * Course saisie par l'opérateur, sans chauffeur ; annulation renseignée selon les paramètres.
     *
     * @param withAuthorAndTime heure et auteur de l'annulation renseignés
     */
    private void insert(String status, boolean withAuthorAndTime, String role, String reason, String fromStatus) {
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " price_estimate_id, created_at, cancelled_at, cancelled_by_user_id, cancelled_by_role,"
                        + " cancellation_reason, cancelled_from_status)"
                        + " VALUES (?, 'OPERATEUR', ?, 2, 2, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '+221700000008', ?, now(), CASE WHEN ? THEN now() END, ?, ?, ?, ?)",
                UUID.randomUUID(),
                status,
                fare,
                UUID.randomUUID(),
                withAuthorAndTime,
                withAuthorAndTime ? UUID.randomUUID() : null,
                role,
                reason,
                fromStatus);
    }

    private static void assertRefused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String constraint) {
        assertThatThrownBy(call)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    private static JdbcTemplate asMigrationRole() {
        return new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
    }
}
