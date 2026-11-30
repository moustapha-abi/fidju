package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.GeoPoint;

/**
 * Migration V45 : index unique partiel {@code rides_open_passenger_uk}, une seule course ouverte par compte passager
 * (ADR 0069, L1-RID-01, issue #413). Éprouvé en SQL sous le rôle d'exécution {@code fidju_app}, sans passer par le
 * service : la base refuse seule ce que le service refuse. Puis le point de sauvegarde du dépôt, dans une transaction
 * réelle.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, identifiants tirés au hasard.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class OpenRidePerPassengerSchemaIntegrationTests {

    private static final String OPEN_INDEX = "rides_open_passenger_uk";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RideRepository rides;

    @Autowired
    private PlatformTransactionManager transactions;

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

    // ---------------------------------------------------------------- la migration et la définition de l'index

    @Test
    void migrationV45IsAppliedByTheMigrationRole() {
        assertThat(asMigrationRole().queryForObject(
                        "SELECT installed_by FROM fidju.flyway_schema_history WHERE version = '45' AND success",
                        String.class))
                .isEqualTo("fidju_migration");
    }

    /** Index unique, partiel, sur le compte seul ; les statuts de son filtre sont ceux de {@link RideStatus}. */
    @Test
    void theIndexIsUniquePartialAndListsTheOpenStatuses() {
        List<String> definitions = jdbc.queryForList(
                "SELECT indexdef FROM pg_indexes WHERE schemaname = 'fidju' AND tablename = 'rides'"
                        + " AND indexname = ?",
                String.class,
                OPEN_INDEX);

        assertThat(definitions).hasSize(1);
        String definition = definitions.get(0);
        assertThat(definition).startsWith("CREATE UNIQUE INDEX " + OPEN_INDEX).contains("(passenger_id)");
        assertThat(definition).contains("passenger_id IS NOT NULL");
        for (RideStatus rideStatus : RideStatus.values()) {
            if (rideStatus.isOpenForPassengerOrder()) {
                assertThat(definition).as(rideStatus.name()).contains("'" + rideStatus.name() + "'");
            } else {
                assertThat(definition).as(rideStatus.name()).doesNotContain("'" + rideStatus.name() + "'");
            }
        }
        assertThat(RideRepository.OPEN_STATUSES)
                .containsExactly(
                        "DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "ACCEPTEE", "SUR_PLACE", "EN_COURSE", "TERMINEE");
    }

    /**
     * Rejoue le verrou et le bloc {@code DO} de V45 sur une base qui contient déjà deux courses ouvertes du même
     * compte (index retiré dans une transaction du rôle propriétaire, annulée à la fin : rien ne reste). L'exception
     * donne le nombre de comptes concernés, jamais leur identifiant.
     */
    @Test
    void theMigrationGuardStopsOnTwoOpenRidesAndNamesNoAccount() throws Exception {
        String migration = new ClassPathResource("db/migration/V45__ride_one_open_per_passenger.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        int lock = migration.indexOf("LOCK TABLE rides IN SHARE MODE;");
        int doBlock = migration.indexOf("DO $$");
        assertThat(lock).as("verrou avant le bloc DO").isNotNegative().isLessThan(doBlock);
        String guard = migration.substring(lock, migration.indexOf("$$;", doBlock) + 3);
        UUID passenger = UUID.randomUUID();

        try (Connection connection = DriverManager.getConnection(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD)) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET search_path TO fidju, public");
                statement.execute("DROP INDEX rides_open_passenger_uk");
                for (String rideStatus : List.of("RECHERCHE", "TERMINEE")) {
                    statement.execute(
                            "INSERT INTO rides (id, origin, status, version, revision, pickup_point, dropoff_point,"
                                    + " fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                                    + " price_estimate_id, passenger_id, created_at) VALUES ('" + UUID.randomUUID()
                                    + "', 'APP', '" + rideStatus + "', 1, 1,"
                                    + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                                    + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, '" + fare
                                    + "', 500, 0, 500, 'CASH', '" + UUID.randomUUID() + "', '" + passenger
                                    + "', now())");
                }

                assertThatThrownBy(() -> statement.execute(guard))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("1 compte(s) passager ont plusieurs courses ouvertes")
                        .hasMessageNotContaining(passenger.toString());
            } finally {
                connection.rollback();
            }
        }

        assertThat(count()).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pg_indexes WHERE schemaname = 'fidju' AND indexname = ?",
                        Integer.class,
                        OPEN_INDEX))
                .isEqualTo(1);
    }

    // ---------------------------------------------------------------- ce que la base refuse et accepte

    /**
     * Statuts ouverts sans attribution (les autres exigent un chauffeur, un véhicule et un service : contrainte
     * {@code rides_assigned_ck}, vérifiée avant l'index ; ils sont éprouvés par l'API et par la définition de l'index).
     */
    @Test
    void aSecondOpenRideOfTheSamePassengerIsRefusedWhateverItsOpenStatus() {
        UUID passenger = UUID.randomUUID();
        insert(passenger, "RECHERCHE");

        for (String second : List.of("DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "TERMINEE")) {
            assertThatThrownBy(() -> insert(passenger, second))
                    .as(second)
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining(OPEN_INDEX);
        }
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void closedRidesAreNotLimited() {
        UUID passenger = UUID.randomUUID();
        insert(passenger, "PAYEE");
        insert(passenger, "PAYEE");
        insertCancelled(passenger);
        insertCancelled(passenger);
        // Une course ouverte est possible à côté des courses payées et annulées.
        insert(passenger, "TERMINEE");

        assertThat(count()).isEqualTo(5);
    }

    @Test
    void anotherPassengerAndRidesWithoutAccountAreNotLimited() {
        UUID passenger = UUID.randomUUID();
        insert(passenger, "RECHERCHE");
        insert(UUID.randomUUID(), "RECHERCHE");
        insertOperatorRide();
        insertOperatorRide();

        assertThat(count()).isEqualTo(4);
    }

    /** Une course payée ou annulée libère le compte : la nouvelle commande est alors possible. */
    @Test
    void thePassengerIsFreedWhenItsRideIsPaidOrCancelled() {
        UUID passenger = UUID.randomUUID();
        UUID first = insert(passenger, "TERMINEE");
        assertThatThrownBy(() -> insert(passenger, "RECHERCHE")).isInstanceOf(DataIntegrityViolationException.class);

        jdbc.update(
                "UPDATE fidju.rides SET status = 'PAYEE', final_price_xof = 500, paid_at = now() WHERE id = ?", first);
        UUID second = insert(passenger, "RECHERCHE");

        jdbc.update(
                "UPDATE fidju.rides SET status = 'ANNULEE', cancelled_at = now(), cancelled_by_user_id = ?,"
                        + " cancelled_by_role = 'PASSENGER', cancellation_reason = 'Motif fictif',"
                        + " cancelled_from_status = 'RECHERCHE' WHERE id = ?",
                UUID.randomUUID(),
                second);
        insert(passenger, "RECHERCHE");
        assertThat(count()).isEqualTo(3);
    }

    // ---------------------------------------------------------------- le point de sauvegarde du dépôt

    /**
     * L'insertion qui perd la course de vitesse revient au point de sauvegarde : la méthode rend {@code false} et la
     * transaction reste utilisable (lecture, écriture, validation), au lieu d'être interrompue par PostgreSQL.
     */
    @Test
    void theSavepointKeepsTheTransactionUsableAfterTheViolation() {
        UUID passenger = UUID.randomUUID();
        insert(passenger, "RECHERCHE");
        UUID other = UUID.randomUUID();

        Boolean[] results = new TransactionTemplate(transactions).execute(status -> {
            boolean insertedForTheBusyPassenger =
                    rides.insertUnlessPassengerHasOpenRide(storedRide(UUID.randomUUID(), passenger));
            // La transaction n'est pas interrompue : lecture et écriture passent encore.
            boolean readable = jdbc.queryForObject("SELECT count(*) FROM fidju.rides", Integer.class) >= 1;
            boolean insertedForAnother = rides.insertUnlessPassengerHasOpenRide(storedRide(UUID.randomUUID(), other));
            return new Boolean[] {insertedForTheBusyPassenger, readable, insertedForAnother};
        });

        assertThat(results).containsExactly(false, true, true);
        assertThat(count()).isEqualTo(2);
        assertThat(rides.hasOpenRide(passenger)).isTrue();
        assertThat(rides.hasOpenRide(other)).isTrue();
        assertThat(rides.hasOpenRide(UUID.randomUUID())).isFalse();
    }

    /** Toute autre violation (ici la clé primaire) n'est pas prise pour un refus de commande : elle est relancée. */
    @Test
    void anotherViolationIsNotTakenForAnOpenRideRefusal() {
        UUID id = UUID.randomUUID();
        insertWithId(id, UUID.randomUUID(), "PAYEE");

        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(
                        status -> rides.insertUnlessPassengerHasOpenRide(storedRide(id, UUID.randomUUID()))))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageNotContaining(OPEN_INDEX);
        assertThat(count()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- outils

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.rides", Integer.class);
    }

    private static StoredRide storedRide(UUID id, UUID passenger) {
        Place pickup = new Place(new GeoPoint(0.1, 0.2), "Départ fictif de test", null);
        Place dropoff = new Place(new GeoPoint(0.3, 0.4), "Arrivée fictive de test", null);
        return new StoredRide(
                id,
                RideOrigin.APP,
                RideStatus.DEMANDEE,
                1L,
                1L,
                null,
                null,
                null,
                pickup,
                dropoff,
                UUID.randomUUID(),
                500L,
                0L,
                500L,
                PaymentMethod.CASH,
                null,
                UUID.randomUUID(),
                null,
                Instant.now(),
                null,
                null,
                null,
                null,
                null,
                null,
                passenger);
    }

    private UUID insert(UUID passenger, String status) {
        UUID id = UUID.randomUUID();
        insertWithId(id, passenger, status);
        return id;
    }

    private void insertWithId(UUID id, UUID passenger, String status) {
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, price_estimate_id,"
                        + " passenger_id, created_at) VALUES (?, 'APP', ?, 1, 1,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, now())",
                id,
                status,
                fare,
                UUID.randomUUID(),
                passenger);
    }

    private void insertCancelled(UUID passenger) {
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, price_estimate_id,"
                        + " passenger_id, created_at, cancelled_at, cancelled_by_user_id, cancelled_by_role,"
                        + " cancellation_reason, cancelled_from_status) VALUES (?, 'APP', 'ANNULEE', 1, 1,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, now(),"
                        + " now(), ?, 'PASSENGER', 'Motif fictif', 'RECHERCHE')",
                UUID.randomUUID(),
                fare,
                UUID.randomUUID(),
                passenger,
                UUID.randomUUID());
    }

    /** Course saisie par l'opérateur : un client, pas de compte passager. */
    private void insertOperatorRide() {
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " price_estimate_id, created_at) VALUES (?, 'OPERATEUR', 'RECHERCHE', 2, 2,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " '+221700000008', ?, now())",
                UUID.randomUUID(),
                fare,
                UUID.randomUUID());
    }

    private static JdbcTemplate asMigrationRole() {
        return new JdbcTemplate(new DriverManagerDataSource(
                TestDatabase.container().getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD));
    }
}
