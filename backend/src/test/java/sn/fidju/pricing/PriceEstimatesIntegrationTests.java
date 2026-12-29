package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static sn.fidju.pricing.PricingSchemaIntegrationTests.INITIAL_FARE;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * API publique {@link PriceEstimates} (contrôle d'une estimation à la création d'une course, pour le module
 * {@code ride}) et table {@code price_estimates} (migration V8), sur une vraie base PostgreSQL avec PostGIS
 * (Testcontainers), sous le rôle d'exécution {@code fidju_app}.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0 ; numéros de test
 * ({@code +22170000000x}) qui ne désignent personne.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class PriceEstimatesIntegrationTests {

    private static final UUID ACCOUNT = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final UUID OTHER_ACCOUNT = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a2");
    private static final UUID ADMIN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000ad");
    private static final PhoneNumber PHONE = PhoneNumber.of("+221700000001");
    private static final PhoneNumber OTHER_PHONE = PhoneNumber.of("+221700000002");

    @Autowired
    private PriceEstimates priceEstimates;

    @Autowired
    private FareAdministration fareAdministration;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void initialFareAndNoEstimate() {
        PricingSchemaIntegrationTests.resetToInitialFare();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    // ---------------------------------------------------------------- contrôle d'une estimation

    @Test
    void aValidEstimateGivesThePriceToFreezeOnTheRide() {
        UUID id = insert(ACCOUNT, "PASSENGER", null, "now()", "now() + interval '10 minutes'");

        EstimateCheck check = priceEstimates.check(id, ACCOUNT, null);

        assertThat(check).isEqualTo(new EstimateCheck.Valid(
                id, INITIAL_FARE, 500, 0, 500, new GeoPoint(0.5, 0.25), new GeoPoint(0.75, 0.125)));
    }

    @Test
    void anUnknownEstimateOrOneOfAnotherAccountIsUnknown() {
        UUID id = insert(ACCOUNT, "PASSENGER", null, "now()", "now() + interval '10 minutes'");

        assertThat(priceEstimates.check(UUID.randomUUID(), ACCOUNT, null)).isInstanceOf(EstimateCheck.Unknown.class);
        assertThat(priceEstimates.check(id, OTHER_ACCOUNT, null)).isInstanceOf(EstimateCheck.Unknown.class);
    }

    @Test
    void anEstimatePastItsValidityIsExpired() {
        UUID id = insert(ACCOUNT, "OPERATOR", null, "now() - interval '20 minutes'", "now() - interval '10 minutes'");

        assertThat(priceEstimates.check(id, ACCOUNT, null)).isInstanceOf(EstimateCheck.Expired.class);
    }

    @Test
    void anEstimateIsExpiredAsSoonAsTheFareChanges() {
        UUID id = insert(ACCOUNT, "PASSENGER", null, "now()", "now() + interval '10 minutes'");
        assertThat(priceEstimates.check(id, ACCOUNT, null)).isInstanceOf(EstimateCheck.Valid.class);

        asAdministrator(() -> fareAdministration.updatePrice(600));

        assertThat(priceEstimates.check(id, ACCOUNT, null)).isInstanceOf(EstimateCheck.Expired.class);
    }

    @Test
    void anUnchangedFareKeepsTheEstimateValid() {
        UUID id = insert(ACCOUNT, "PASSENGER", null, "now()", "now() + interval '10 minutes'");

        // Même prix : aucune nouvelle version du tarif, l'estimation reste valide.
        asAdministrator(() -> fareAdministration.updatePrice(500));

        assertThat(priceEstimates.check(id, ACCOUNT, null)).isInstanceOf(EstimateCheck.Valid.class);
    }

    @Test
    void anOperatorEstimateHoldsForItsCustomerPhoneOnly() {
        UUID id = insert(ACCOUNT, "OPERATOR", PHONE.value(), "now()", "now() + interval '10 minutes'");

        assertThat(priceEstimates.check(id, ACCOUNT, PHONE)).isInstanceOf(EstimateCheck.Valid.class);
        assertThat(priceEstimates.check(id, ACCOUNT, OTHER_PHONE))
                .isInstanceOf(EstimateCheck.CustomerPhoneMismatch.class);
        assertThat(priceEstimates.check(id, ACCOUNT, null)).isInstanceOf(EstimateCheck.CustomerPhoneMismatch.class);
    }

    @Test
    void anEstimateWithoutCustomerPhoneHoldsForAnyPhone() {
        UUID id = insert(ACCOUNT, "OPERATOR", null, "now()", "now() + interval '10 minutes'");

        assertThat(priceEstimates.check(id, ACCOUNT, OTHER_PHONE)).isInstanceOf(EstimateCheck.Valid.class);
    }

    @Test
    void theCheckWritesNothing() {
        UUID id = insert(ACCOUNT, "OPERATOR", PHONE.value(), "now()", "now() + interval '10 minutes'");
        String before = state(id);

        priceEstimates.check(id, ACCOUNT, OTHER_PHONE);
        priceEstimates.check(id, ACCOUNT, PHONE);

        assertThat(state(id)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.price_estimates", Integer.class)).isEqualTo(1);
    }

    @Test
    void aFareChangeWaitsForTheTransactionThatChecksAnEstimate() throws Exception {
        UUID id = insert(ACCOUNT, "PASSENGER", null, "now()", "now() + interval '10 minutes'");
        CountDownLatch checked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Transaction d'une création de course : contrôle de l'estimation, puis attente avant la validation.
            Future<EstimateCheck> ride = pool.submit(() -> new TransactionTemplate(transactionManager).execute(s -> {
                EstimateCheck result = priceEstimates.check(id, ACCOUNT, null);
                checked.countDown();
                await(release);
                return result;
            }));
            assertThat(checked.await(10, TimeUnit.SECONDS)).isTrue();

            // Une modification du tarif lancée pendant ce temps attend la fin de cette transaction.
            Future<?> fareChange = pool.submit(() -> asAdministrator(() -> fareAdministration.updatePrice(700)));
            Thread.sleep(500);
            assertThat(fareChange.isDone()).isFalse();

            release.countDown();
            assertThat(ride.get(10, TimeUnit.SECONDS)).isInstanceOf(EstimateCheck.Valid.class);
            fareChange.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertThat(priceEstimates.check(id, ACCOUNT, null)).isInstanceOf(EstimateCheck.Expired.class);
    }

    // ---------------------------------------------------------------- table price_estimates (V8)

    @Test
    void migrationV8IsAppliedByTheMigrationRoleWithBigintAndGeographyColumns() {
        assertThat(jdbc.queryForObject(
                        "SELECT tableowner FROM pg_tables WHERE schemaname = 'fidju' AND tablename = 'price_estimates'",
                        String.class))
                .isEqualTo("fidju_migration");
        assertThat(jdbc.queryForList(
                        "SELECT column_name || ':' || udt_name FROM information_schema.columns"
                                + " WHERE table_schema = 'fidju' AND table_name = 'price_estimates' ORDER BY column_name",
                        String.class))
                .containsExactly(
                        "amount_due_xof:int8",
                        "created_at:timestamptz",
                        "created_by_role:varchar",
                        "created_by_user_id:uuid",
                        "customer_phone:varchar",
                        "discount_xof:int8",
                        "dropoff:geography",
                        "expires_at:timestamptz",
                        "fare_id:uuid",
                        "id:uuid",
                        "pickup:geography",
                        "price_xof:int8",
                        "promo_code_id:uuid");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'fidju'"
                                + " AND table_name IN ('price_estimates', 'pricing_idempotent_requests')"
                                + " AND column_default IS NOT NULL",
                        Integer.class))
                .isZero();
    }

    @Test
    void theRuntimeRoleCanReadInsertAndDeleteButNeverRewriteAnEstimate() {
        for (String privilege : new String[] {"SELECT", "INSERT", "DELETE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.price_estimates', ?)", Boolean.class, privilege))
                    .as("%s sur fidju.price_estimates", privilege)
                    .isTrue();
        }
        for (String privilege : new String[] {"UPDATE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.price_estimates', ?)", Boolean.class, privilege))
                    .as("%s sur fidju.price_estimates", privilege)
                    .isFalse();
        }
        UUID id = insert(ACCOUNT, "PASSENGER", null, "now()", "now() + interval '10 minutes'");
        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.price_estimates SET price_xof = 1 WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("permission denied");
    }

    @Test
    void theTableRefusesInconsistentEstimates() {
        // Numéro saisi par un autre rôle que l'opérateur, ou hors du format du contrat.
        assertRefused(() -> insert(ACCOUNT, "PASSENGER", PHONE.value(), "now()", "now() + interval '1 minute'"),
                "price_estimates_customer_phone_operator_ck");
        assertRefused(() -> insert(ACCOUNT, "OPERATOR", "770000001", "now()", "now() + interval '1 minute'"),
                "price_estimates_customer_phone_ck");
        // Rôle hors x-roles, validité nulle.
        assertRefused(() -> insert(ACCOUNT, "ADMIN", null, "now()", "now() + interval '1 minute'"),
                "price_estimates_created_by_role_ck");
        assertRefused(() -> insert(ACCOUNT, "PASSENGER", null, "now()", "now()"), "price_estimates_validity_ck");
        // Montants incohérents et tarif inconnu.
        assertRefused(() -> insertRaw(INITIAL_FARE, 500, 100, 500), "price_estimates_amount_due_xof_ck");
        assertRefused(() -> insertRaw(INITIAL_FARE, 500, 600, -100), "price_estimates_discount_xof_ck");
        assertRefused(() -> insertRaw(INITIAL_FARE, 0, 0, 0), "price_estimates_price_xof_ck");
        assertRefused(() -> insertRaw(UUID.randomUUID(), 500, 0, 500), "price_estimates_fare_fk");
    }

    // ---------------------------------------------------------------- outils

    /** Estimation de 500 XOF sur le tarif initial, écrite directement en SQL sous {@code fidju_app}. */
    private UUID insert(UUID author, String role, String phone, String createdAt, String expiresAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.price_estimates (id, fare_id, price_xof, discount_xof, amount_due_xof, pickup,"
                        + " dropoff, created_by_user_id, created_by_role, customer_phone, created_at, expires_at)"
                        + " VALUES (?, ?, 500, 0, 500, ST_SetSRID(ST_MakePoint(0.25, 0.5), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.125, 0.75), 4326)::geography, ?, ?, ?,"
                        + " date_trunc('milliseconds', " + createdAt + "), date_trunc('milliseconds', " + expiresAt
                        + "))",
                id, INITIAL_FARE, author, role, phone);
        return id;
    }

    private void insertRaw(UUID fareId, long price, long discount, long amountDue) {
        jdbc.update("INSERT INTO fidju.price_estimates (id, fare_id, price_xof, discount_xof, amount_due_xof, pickup,"
                        + " dropoff, created_by_user_id, created_by_role, customer_phone, created_at, expires_at)"
                        + " VALUES (?, ?, ?, ?, ?, ST_SetSRID(ST_MakePoint(0, 0), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0, 0), 4326)::geography, ?, 'PASSENGER', NULL, now(),"
                        + " now() + interval '1 minute')",
                UUID.randomUUID(), fareId, price, discount, amountDue, ACCOUNT);
    }

    private static void assertRefused(Runnable insert, String constraint) {
        assertThatThrownBy(insert::run).isInstanceOf(DataAccessException.class).hasMessageContaining(constraint);
    }

    private String state(UUID id) {
        return jdbc.queryForObject(
                "SELECT fare_id || '|' || price_xof || '|' || coalesce(customer_phone, '-') || '|' || expires_at"
                        + " FROM fidju.price_estimates WHERE id = ?",
                String.class, id);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Attente trop longue.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void asAdministrator(Runnable call) {
        Jwt jwt = Jwt.withTokenValue("jeton-de-test").header("alg", "none").subject(ADMIN.toString()).build();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        SecurityContextHolder.setContext(context);
        try {
            call.run();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
