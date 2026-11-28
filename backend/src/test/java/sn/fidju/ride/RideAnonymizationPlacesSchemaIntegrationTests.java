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
 * Migration V38 (départ, arrivée et motif d'une course anonymisée, L1-RID-05 partie 3) : contraintes et garde de la
 * table {@code rides}, éprouvées en SQL sous le rôle d'exécution {@code fidju_app} et sous le propriétaire du schéma
 * {@code fidju_migration}, sans passer par le service.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéro de test
 * ({@code +221700000008}), libellés et motifs inventés, identifiants tirés au hasard.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class RideAnonymizationPlacesSchemaIntegrationTests {

    private static final String PHONE = "+221700000008";
    private static final String REASON = "Motif fictif de test";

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
    void migrationV38IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '38' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
    }

    @Test
    void thePickupPointIsNullable() {
        assertThat(jdbc.queryForObject(
                        "SELECT is_nullable FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'rides' AND column_name = 'pickup_point'",
                        String.class))
                .isEqualTo("YES");
    }

    // ---------------------------------------------------------------- départ

    @Test
    void aRideNotAnonymizedWithoutPickupIsRefused() {
        assertRefused(() -> insert(Row.app().pickup(false)), "rides_pickup_ck");
        assertRefused(() -> insert(Row.app().pickup(false).dropoff(false)), "rides_pickup_ck");
        // Une course saisie par l'opérateur, complète sauf le départ : toujours refusée.
        assertRefused(() -> insert(Row.operator().pickup(false)), "rides_pickup_ck");
    }

    @Test
    void anOperatorRideNotAnonymizedWithoutPhoneOrDropoffIsStillRefused() {
        assertRefused(() -> insert(Row.operator().phone(null)), "rides_operator_ck");
        assertRefused(() -> insert(Row.operator().dropoff(false)), "rides_operator_ck");
        assertRefused(() -> insert(Row.operator().estimate(false)), "rides_operator_ck");
    }

    @Test
    void anAnonymizedRideWithoutPlacesIsAccepted() {
        insert(Row.app().anonymized());
        insert(Row.operator().anonymized());
        // Course hélée sans destination : le départ seul disparaît, l'arrivée était déjà absente.
        insert(Row.app().dropoff(false).anonymized());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.rides WHERE anonymized_at IS NOT NULL AND pickup_point IS NULL",
                        Integer.class))
                .isEqualTo(3);
    }

    @Test
    void aRideNotAnonymizedKeepsItsPlaces() {
        insert(Row.app().pickupLabel("Départ fictif").dropoffLabel("Arrivée fictive"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.rides WHERE pickup_point IS NOT NULL AND dropoff_point IS NOT NULL",
                        Integer.class))
                .isEqualTo(1);
    }

    @Test
    void anAnonymizedRideKeepsNoPointNorPlaceLabel() {
        assertRefused(() -> insert(Row.app().anonymized().pickup(true)), "rides_anonymized_ck");
        assertRefused(() -> insert(Row.app().anonymized().dropoff(true)), "rides_anonymized_ck");
        assertRefused(() -> insert(Row.app().anonymized().pickupLabel("Départ fictif")), "rides_anonymized_ck");
        assertRefused(
                () -> insert(Row.app().anonymized().dropoff(true).dropoffLabel("Arrivée fictive")),
                "rides_anonymized_ck");
        assertRefused(() -> insert(Row.app().anonymized().dropoffLabel("Arrivée fictive")), "rides_anonymized_ck");
    }

    // ---------------------------------------------------------------- motif d'annulation

    @Test
    void aCancelledRideNotAnonymizedStillNeedsItsReason() {
        insert(Row.app().cancelled(REASON));
        assertRefused(() -> insert(Row.app().cancelled(null)), "rides_cancellation_ck");
    }

    @Test
    void anAnonymizedCancelledRideHasNoReasonButKeepsTheRestOfTheCancellation() {
        insert(Row.app().cancelled(null).anonymized());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.rides WHERE status = 'ANNULEE' AND cancellation_reason IS NULL"
                                + " AND cancelled_at IS NOT NULL AND cancelled_by_user_id IS NOT NULL"
                                + " AND cancelled_by_role IS NOT NULL AND cancelled_from_status IS NOT NULL"
                                + " AND anonymized_at IS NOT NULL",
                        Integer.class))
                .isEqualTo(1);
    }

    @Test
    void anAnonymizedRideKeepsNoReason() {
        assertRefused(() -> insert(Row.app().cancelled(REASON).anonymized()), "rides_anonymized_ck");
    }

    @Test
    void aReasonOnARideThatIsNotCancelledIsStillRefused() {
        assertRefused(() -> insert(Row.app().status("TERMINEE").reason(REASON)), "rides_cancellation_ck");
    }

    // ---------------------------------------------------------------- garde

    @Test
    void theGuardRefusesRewritingAPlaceOrTheReasonForTheAppAndForTheOwner() {
        UUID id = insert(Row.app().cancelled(null).anonymized());
        for (JdbcTemplate role : new JdbcTemplate[] {jdbc, asMigrationRole()}) {
            assertGuardRefuses(() -> role.update(
                    "UPDATE fidju.rides SET pickup_point = ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography"
                            + " WHERE id = ?",
                    id));
            assertGuardRefuses(
                    () -> role.update("UPDATE fidju.rides SET pickup_label = 'Départ fictif' WHERE id = ?", id));
            assertGuardRefuses(() -> role.update(
                    "UPDATE fidju.rides SET dropoff_point = ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography"
                            + " WHERE id = ?",
                    id));
            assertGuardRefuses(
                    () -> role.update("UPDATE fidju.rides SET dropoff_label = 'Arrivée fictive' WHERE id = ?", id));
            assertGuardRefuses(
                    () -> role.update("UPDATE fidju.rides SET cancellation_reason = ? WHERE id = ?", REASON, id));
        }
        assertThat(jdbc.queryForObject(
                        "SELECT pickup_point IS NULL AND pickup_label IS NULL AND dropoff_point IS NULL"
                                + " AND dropoff_label IS NULL AND cancellation_reason IS NULL"
                                + " FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        id))
                .isTrue();
    }

    @Test
    void theGuardLetsAStatusAndRevisionChangeThroughOnAnAnonymizedRide() {
        UUID id = insert(Row.app().status("TERMINEE").anonymized());
        assertThat(jdbc.update("UPDATE fidju.rides SET status = 'PAYEE', revision = revision + 1 WHERE id = ?", id))
                .isEqualTo(1);
        assertThat(asMigrationRole().update("UPDATE fidju.rides SET revision = revision + 1 WHERE id = ?", id))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status || ':' || revision FROM fidju.rides WHERE id = ?", String.class, id))
                .isEqualTo("PAYEE:4");
    }

    @Test
    void theGuardLetsTheFirstAnonymizationThroughInASingleStatement() {
        UUID id = insert(Row.operator().pickupLabel("Départ fictif").dropoffLabel("Arrivée fictive"));
        assertThat(jdbc.update(
                        "UPDATE fidju.rides SET customer_phone = NULL, customer_name = NULL, customer_language = NULL,"
                                + " driver_note = NULL, pickup_landmark_id = NULL, dropoff_landmark_id = NULL,"
                                + " pickup_point = NULL, pickup_label = NULL, dropoff_point = NULL,"
                                + " dropoff_label = NULL, cancellation_reason = NULL, anonymized_at = now(),"
                                + " revision = revision + 1 WHERE id = ?",
                        id))
                .isEqualTo(1);
    }

    @Test
    void markingARideAnonymizedWithoutErasingItsPlacesIsRefused() {
        UUID id = insert(Row.operator().pickupLabel("Départ fictif"));
        // Le marqueur seul, ou le client seul : une course ne passe jamais « à moitié » à l'état anonymisé.
        assertRefused(
                () -> jdbc.update(
                        "UPDATE fidju.rides SET customer_phone = NULL, customer_name = NULL, customer_language = NULL,"
                                + " driver_note = NULL, anonymized_at = now() WHERE id = ?",
                        id),
                "rides_anonymized_ck");
        assertThat(jdbc.queryForObject("SELECT anonymized_at IS NULL FROM fidju.rides WHERE id = ?", Boolean.class, id))
                .isTrue();
    }

    private static void assertRefused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String constraint) {
        assertThatThrownBy(call)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    private static void assertGuardRefuses(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertRefused(call, "rides_anonymized_guard");
    }

    private UUID insert(Row ride) {
        UUID id = UUID.randomUUID();
        boolean cancelled = ride.status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, pickup_label,"
                        + " dropoff_point, dropoff_label, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, price_estimate_id, cancelled_at, cancelled_by_user_id,"
                        + " cancelled_by_role, cancelled_from_status, cancellation_reason, created_at, anonymized_at,"
                        + " passenger_id)"
                        + " VALUES (?, ?, ?, 2, 2,"
                        + " CASE WHEN ? THEN ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography END, ?,"
                        + " CASE WHEN ? THEN ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography END, ?,"
                        + " ?, 500, 0, 500, 'CASH', ?, ?,"
                        + " CASE WHEN ? THEN now() END, CASE WHEN ? THEN gen_random_uuid() END,"
                        + " CASE WHEN ? THEN 'OPERATOR' END, CASE WHEN ? THEN 'RECHERCHE' END, ?,"
                        + " now() - interval '1 day', CASE WHEN ? THEN now() END,"
                        + " CASE WHEN ? THEN gen_random_uuid() END)",
                id,
                ride.origin,
                ride.status,
                ride.pickup,
                ride.pickupLabel,
                ride.dropoff,
                ride.dropoffLabel,
                fare,
                ride.phone,
                ride.estimate ? UUID.randomUUID() : null,
                cancelled,
                cancelled,
                cancelled,
                cancelled,
                ride.reason,
                ride.anonymized,
                ride.origin.equals("APP"));
        return id;
    }

    /** Course complète par défaut (départ et arrivée), non anonymisée ; {@code operator()} ajoute le client. */
    private static final class Row {
        String origin = "APP";
        String status = "TERMINEE";
        String phone;
        String reason;
        String pickupLabel;
        String dropoffLabel;
        boolean estimate;
        boolean pickup = true;
        boolean dropoff = true;
        boolean anonymized;

        static Row app() {
            return new Row();
        }

        static Row operator() {
            Row row = new Row();
            row.origin = "OPERATEUR";
            row.phone = PHONE;
            row.estimate = true;
            return row;
        }

        Row phone(String value) {
            phone = value;
            return this;
        }

        Row status(String value) {
            status = value;
            return this;
        }

        Row reason(String value) {
            reason = value;
            return this;
        }

        Row cancelled(String value) {
            status = "ANNULEE";
            reason = value;
            return this;
        }

        Row pickupLabel(String value) {
            pickupLabel = value;
            return this;
        }

        Row dropoffLabel(String value) {
            dropoffLabel = value;
            return this;
        }

        Row estimate(boolean value) {
            estimate = value;
            return this;
        }

        Row pickup(boolean value) {
            pickup = value;
            return this;
        }

        Row dropoff(boolean value) {
            dropoff = value;
            return this;
        }

        /** Course anonymisée : plus de numéro, de départ ni d'arrivée ; le test peut les remettre pour les refuser. */
        Row anonymized() {
            anonymized = true;
            phone = null;
            pickup = false;
            dropoff = false;
            return this;
        }
    }

    private static JdbcTemplate asMigrationRole() {
        return new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
    }
}
