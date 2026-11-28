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
 * Migration V37 (marqueur et garde de l'anonymisation des courses, L1-RID-05 partie 1, et leur forme complète par V38,
 * partie 3, voir {@link RideAnonymizationPlacesSchemaIntegrationTests}) : contraintes et déclencheur
 * de la table {@code rides}, éprouvés en SQL sous le rôle d'exécution {@code fidju_app} et sous le propriétaire du
 * schéma {@code fidju_migration}, sans passer par le service.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéros de test
 * ({@code +22170000000x}), noms et indications inventés, identifiants tirés au hasard.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class RideAnonymizationSchemaIntegrationTests {

    private static final String PHONE = "+221700000009";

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
    void migrationV37IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '37' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
    }

    @Test
    void theMarkerIsNullableAndTheDueIndexIsPartial() {
        assertThat(jdbc.queryForObject(
                        "SELECT is_nullable FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name = 'rides' AND column_name = 'anonymized_at'",
                        String.class))
                .isEqualTo("YES");
        assertThat(jdbc.queryForObject(
                        "SELECT indexdef FROM pg_indexes WHERE schemaname = 'fidju'"
                                + " AND indexname = 'rides_anonymization_due_idx'",
                        String.class))
                .contains("(created_at, id)")
                .contains("WHERE (anonymized_at IS NULL)");
    }

    @Test
    void aRideWithoutPhoneAndNotAnonymizedIsStillRefused() {
        assertRefused(() -> insert(RideRow.operator().phone(null).dropoff(true)), "rides_operator_ck");
        // Même avec le reste du client effacé : seule l'anonymisation dispense du numéro.
        assertRefused(() -> insert(RideRow.operator().phone(null).dropoff(false)), "rides_operator_ck");
        assertRefused(() -> insert(RideRow.operator().estimate(false)), "rides_operator_ck");
        assertRefused(() -> insert(RideRow.operator().dropoff(false)), "rides_operator_ck");
    }

    @Test
    void anAnonymizedOperatorRideWithoutPhoneIsAccepted() {
        insert(RideRow.operator().phone(null).anonymized());
        insert(RideRow.operator().phone(null).dropoff(false).anonymized());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.rides WHERE anonymized_at IS NOT NULL", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void anAnonymizedOperatorRideStillHasItsEstimate() {
        assertRefused(() -> insert(RideRow.operator().phone(null).estimate(false).anonymized()), "rides_operator_ck");
    }

    @Test
    void anAnonymizedRideKeepsNoCustomerColumnNorLandmark() {
        assertRefused(() -> insert(RideRow.operator().anonymized()), "rides_anonymized_ck");
        assertRefused(() -> insert(RideRow.operator().phone(null).name("Nom fictif").anonymized()), "rides_anonymized_ck");
        assertRefused(() -> insert(RideRow.operator().phone(null).language("fr").anonymized()), "rides_anonymized_ck");
        assertRefused(
                () -> insert(RideRow.operator().phone(null).note("Indication fictive").anonymized()),
                "rides_anonymized_ck");
        assertRefused(
                () -> insert(RideRow.operator().phone(null).pickupLandmark(UUID.randomUUID()).anonymized()),
                "rides_anonymized_ck");
        assertRefused(
                () -> insert(RideRow.operator().phone(null).dropoffLandmark(UUID.randomUUID()).anonymized()),
                "rides_anonymized_ck");
    }

    @Test
    void aRideCannotBeAnonymizedBeforeItIsCreated() {
        assertRefused(() -> insert(RideRow.operator().phone(null).anonymizedBeforeCreation()), "rides_anonymized_ck");
    }

    @Test
    void aRideNotAnonymizedKeepsItsCustomerColumns() {
        insert(RideRow.operator().name("Nom fictif").language("wo").note("Indication fictive"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.rides", Integer.class)).isEqualTo(1);
    }

    @Test
    void theGuardRefusesResettingTheMarkerForTheAppAndForTheOwner() {
        UUID id = insert(RideRow.operator().phone(null).anonymized());
        assertGuardRefuses(() -> jdbc.update("UPDATE fidju.rides SET anonymized_at = NULL WHERE id = ?", id));
        assertGuardRefuses(
                () -> asMigrationRole().update("UPDATE fidju.rides SET anonymized_at = NULL WHERE id = ?", id));
        assertGuardRefuses(() -> jdbc.update(
                "UPDATE fidju.rides SET anonymized_at = anonymized_at + interval '1 second' WHERE id = ?", id));
        assertGuardRefuses(() -> asMigrationRole().update(
                "UPDATE fidju.rides SET anonymized_at = anonymized_at + interval '1 second' WHERE id = ?", id));
        assertThat(jdbc.queryForObject("SELECT anonymized_at IS NOT NULL FROM fidju.rides WHERE id = ?", Boolean.class, id))
                .isTrue();
    }

    @Test
    void theGuardRefusesRewritingAnErasedColumnForTheAppAndForTheOwner() {
        UUID id = insert(RideRow.operator().phone(null).anonymized());
        for (JdbcTemplate role : new JdbcTemplate[] {jdbc, asMigrationRole()}) {
            assertGuardRefuses(() -> role.update("UPDATE fidju.rides SET customer_phone = ? WHERE id = ?", PHONE, id));
            assertGuardRefuses(
                    () -> role.update("UPDATE fidju.rides SET customer_name = 'Nom fictif' WHERE id = ?", id));
            assertGuardRefuses(() -> role.update("UPDATE fidju.rides SET customer_language = 'fr' WHERE id = ?", id));
            assertGuardRefuses(
                    () -> role.update("UPDATE fidju.rides SET driver_note = 'Indication fictive' WHERE id = ?", id));
            assertGuardRefuses(() -> role.update(
                    "UPDATE fidju.rides SET pickup_landmark_id = ? WHERE id = ?", UUID.randomUUID(), id));
            assertGuardRefuses(() -> role.update(
                    "UPDATE fidju.rides SET dropoff_landmark_id = ? WHERE id = ?", UUID.randomUUID(), id));
        }
        assertThat(jdbc.queryForObject("SELECT customer_phone IS NULL FROM fidju.rides WHERE id = ?", Boolean.class, id))
                .isTrue();
    }

    @Test
    void theGuardLetsAStatusAndRevisionChangeThrough() {
        UUID id = insert(RideRow.operator().phone(null).anonymized());
        assertThat(jdbc.update("UPDATE fidju.rides SET status = 'PAYEE', revision = revision + 1 WHERE id = ?", id))
                .isEqualTo(1);
        assertThat(asMigrationRole().update("UPDATE fidju.rides SET revision = revision + 1 WHERE id = ?", id))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status || ':' || revision FROM fidju.rides WHERE id = ?", String.class, id))
                .isEqualTo("PAYEE:4");
    }

    @Test
    void theGuardLetsTheFirstAnonymizationThrough() {
        UUID id = insert(RideRow.operator());
        assertThat(jdbc.update(
                        "UPDATE fidju.rides SET customer_phone = NULL, customer_name = NULL, customer_language = NULL,"
                                + " driver_note = NULL, pickup_point = NULL, dropoff_point = NULL, anonymized_at = now(),"
                                + " revision = revision + 1 WHERE id = ?",
                        id))
                .isEqualTo(1);
        // Un second effacement identique (mêmes valeurs, même marqueur) ne change rien et n'est pas refusé.
        assertThat(jdbc.update("UPDATE fidju.rides SET customer_phone = NULL WHERE id = ?", id)).isEqualTo(1);
    }

    @Test
    void theGuardDoesNotConcernARideNotYetAnonymized() {
        UUID id = insert(RideRow.operator());
        assertThat(jdbc.update("UPDATE fidju.rides SET customer_name = 'Autre nom fictif' WHERE id = ?", id))
                .isEqualTo(1);
    }

    private static void assertRefused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String constraint) {
        assertThatThrownBy(call)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    private static void assertGuardRefuses(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertRefused(call, "rides_anonymized_guard");
    }

    private UUID insert(RideRow ride) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " customer_name, customer_language, price_estimate_id, driver_note, pickup_landmark_id,"
                        + " dropoff_landmark_id, created_at, anonymized_at)"
                        + " VALUES (?, 'OPERATEUR', 'TERMINEE', 2, 2,"
                        + " CASE WHEN ? THEN ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography END,"
                        + " CASE WHEN ? THEN ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography END, ?, 500, 0, 500,"
                        + " 'CASH', ?, ?, ?, ?, ?, ?, ?, now() - interval '1 day',"
                        + " CASE ? WHEN 1 THEN now() WHEN 2 THEN now() - interval '2 days' END)",
                id,
                ride.pickup,
                ride.dropoff,
                fare,
                ride.phone,
                ride.name,
                ride.language,
                ride.estimate ? UUID.randomUUID() : null,
                ride.note,
                ride.pickupLandmark,
                ride.dropoffLandmark,
                ride.anonymization);
        return id;
    }

    /** Course saisie par l'opérateur, avec numéro, estimation et arrivée par défaut ; non anonymisée. */
    private static final class RideRow {
        String phone = PHONE;
        String name;
        String language;
        String note;
        UUID pickupLandmark;
        UUID dropoffLandmark;
        boolean estimate = true;
        boolean pickup = true;
        boolean dropoff = true;
        /** 0 : non anonymisée, 1 : anonymisée après la création, 2 : anonymisée avant la création. */
        int anonymization;

        static RideRow operator() {
            return new RideRow();
        }

        RideRow phone(String value) {
            phone = value;
            return this;
        }

        RideRow name(String value) {
            name = value;
            return this;
        }

        RideRow language(String value) {
            language = value;
            return this;
        }

        RideRow note(String value) {
            note = value;
            return this;
        }

        RideRow pickupLandmark(UUID value) {
            pickupLandmark = value;
            return this;
        }

        RideRow dropoffLandmark(UUID value) {
            dropoffLandmark = value;
            return this;
        }

        RideRow estimate(boolean value) {
            estimate = value;
            return this;
        }

        RideRow dropoff(boolean value) {
            dropoff = value;
            return this;
        }

        /** Course anonymisée après sa création : départ et arrivée déjà effacés (V38), le reste au choix du test. */
        RideRow anonymized() {
            anonymization = 1;
            pickup = false;
            dropoff = false;
            return this;
        }

        RideRow anonymizedBeforeCreation() {
            anonymization = 2;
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
