package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.PassengerDataEraser;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Effacement à l'échéance des données d'un compte passager tenues par le module Tarification (L1-ACC-03,
 * {@link PricingPassengerDataEraser}), sur la vraie base PostgreSQL (Testcontainers), sous le rôle {@code fidju_app}.
 * L'échéance et l'interrupteur sont portés par le module Comptes ({@code PassengerErasureIntegrationTests}).
 *
 * <p><strong>Données de test fictives</strong> : numéros, codes, lieux et identifiants inventés.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class PricingPassengerErasureIntegrationTests {

    private static final String PHONE = "+221700000009";
    private static final Instant CREATED = Instant.parse("2026-12-01T08:00:00Z");

    /** Toutes les tables du module qui portent un compte appelant. Une nouvelle s'ajoute ici et à l'effacement. */
    private static final List<String> ACCOUNT_TABLES = List.of(
            "price_estimates", "promo_code_redemptions", "promo_code_attempts", "pricing_idempotent_requests");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private List<PassengerDataEraser> erasers;

    private final UUID passenger = UUID.randomUUID();
    private final UUID otherPassenger = UUID.randomUUID();
    private final UUID operator = UUID.randomUUID();
    private final UUID ride = UUID.randomUUID();
    private UUID code;
    private UUID estimate;

    @BeforeEach
    void seed() {
        emptyTables();
        code = UUID.randomUUID();
        TestDatabase.owner().update(
                "INSERT INTO fidju.promo_codes (id, code, discount_type, discount_amount_xof, valid_from,"
                        + " usage_count, first_used_at, active, created_by_user_id, created_at)"
                        + " VALUES (?, 'EFFACE-1', 'FIXED_AMOUNT', 100, ?, 3, ?, true, ?, ?)",
                code, at(CREATED), at(CREATED), UUID.randomUUID(), at(CREATED));

        estimate = estimate(passenger, "PASSENGER", null);
        estimate(otherPassenger, "PASSENGER", null);
        // Saisie par l'opérateur au numéro du passager : sans compte passager.
        estimate(operator, "OPERATOR", PHONE);

        redemption(ride, passenger, passenger, "PASSENGER", null);
        redemption(UUID.randomUUID(), otherPassenger, otherPassenger, "PASSENGER", null);
        redemption(UUID.randomUUID(), null, operator, "OPERATOR", PHONE);

        for (UUID account : List.of(passenger, otherPassenger)) {
            jdbc.update("INSERT INTO fidju.promo_code_attempts (id, user_id, attempted_at) VALUES (?, ?, ?)",
                    UUID.randomUUID(), account, at(CREATED));
            jdbc.update("INSERT INTO fidju.pricing_idempotent_requests (id, caller_id, idempotency_key, operation,"
                            + " request_hash, response_status, response_body, created_at)"
                            + " VALUES (?, ?, ?, 'createPriceEstimate', decode(repeat('00', 32), 'hex'), 201, '{}', ?)",
                    UUID.randomUUID(), account, UUID.randomUUID(), at(CREATED));
        }
    }

    @AfterEach
    void emptyTables() {
        JdbcTemplate owner = TestDatabase.owner();
        owner.update("DELETE FROM fidju.rides WHERE id = ?", ride);
        owner.execute("DELETE FROM fidju.promo_code_redemptions");
        owner.execute("DELETE FROM fidju.price_estimates");
        owner.execute("DELETE FROM fidju.promo_code_attempts");
        owner.execute("DELETE FROM fidju.pricing_idempotent_requests");
        owner.execute("DELETE FROM fidju.promo_code_changes");
        owner.execute("DELETE FROM fidju.promo_codes");
    }

    @Test
    void nothingOfTheAccountRemainsAndTheRestIsUntouched(CapturedOutput output) {
        String untouched = untouched();
        String codes = rows("promo_codes", "true");
        String usage = jdbc.queryForObject(
                "SELECT concat_ws('|', promo_code_id, discount_xof, status, applied_by_role, created_at)"
                        + " FROM fidju.promo_code_redemptions WHERE ride_id = ?",
                String.class, ride);

        erase(passenger);

        for (String table : ACCOUNT_TABLES) {
            assertThat(rows(table, "to_jsonb(t)::text LIKE '%" + passenger + "%'")).as(table).isNull();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.price_estimates", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.promo_code_attempts", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.pricing_idempotent_requests", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.promo_code_redemptions", Integer.class))
                .isEqualTo(3);
        assertThat(jdbc.queryForMap("SELECT passenger_user_id, applied_by_user_id, passenger_detached_at"
                        + " FROM fidju.promo_code_redemptions WHERE ride_id = ?", ride))
                .containsEntry("passenger_user_id", null)
                .containsEntry("applied_by_user_id", null)
                .doesNotContainEntry("passenger_detached_at", null);
        assertThat(jdbc.queryForObject(
                        "SELECT concat_ws('|', promo_code_id, discount_xof, status, applied_by_role, created_at)"
                                + " FROM fidju.promo_code_redemptions WHERE ride_id = ?",
                        String.class, ride))
                .isEqualTo(usage);
        // Compteurs du code inchangés : l'usage a bien eu lieu.
        assertThat(rows("promo_codes", "true")).isEqualTo(codes);
        assertThat(untouched()).isEqualTo(untouched);
        assertThat(output.getAll()).doesNotContain(PHONE);
    }

    @Test
    void aSecondErasureChangesNothing() {
        erase(passenger);
        String state = state();

        erase(passenger);

        assertThat(state()).isEqualTo(state);
    }

    @Test
    void anEstimateTakenByARideIsDeletedAndTheRideIsUnchanged() {
        jdbc.update("INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, pickup_point,"
                        + " dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof, payment_method,"
                        + " created_at, price_estimate_id)"
                        + " SELECT ?, 'APP', 'RECHERCHE', 1, 1, ?, pickup, dropoff, fare_id, price_xof, discount_xof,"
                        + " amount_due_xof, 'CASH', created_at, id FROM fidju.price_estimates WHERE id = ?",
                ride, passenger, estimate);
        String before = rows("rides", "true");

        erase(passenger);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.price_estimates WHERE id = ?", Integer.class, estimate))
                .isZero();
        assertThat(rows("rides", "true")).isEqualTo(before);
    }

    @Test
    void theAccountOfAUseCanOnlyBeRemoved() {
        String update = "UPDATE fidju.promo_code_redemptions SET ";
        String where = " WHERE ride_id = ?";
        assertThatThrownBy(() -> jdbc.update(
                        update + "passenger_user_id = ?" + where, UUID.randomUUID(), ride))
                .hasStackTraceContaining("promo_code_redemptions_account_guard");
        assertThatThrownBy(() -> jdbc.update(update + "applied_by_user_id = NULL" + where, ride))
                .hasStackTraceContaining("promo_code_redemptions_account_guard");
        // Un usage saisi par l'opérateur ne se détache pas.
        assertThatThrownBy(() -> jdbc.update(update + "applied_by_user_id = NULL, passenger_detached_at = now()"
                        + " WHERE applied_by_role = 'OPERATOR'"))
                .hasStackTraceContaining("promo_code_redemptions_passenger_ck");

        erase(passenger);

        assertThatThrownBy(() -> jdbc.update(
                        update + "applied_by_user_id = ?" + where, passenger, ride))
                .hasStackTraceContaining("promo_code_redemptions_account_guard");
        assertThatThrownBy(() -> jdbc.update(update + "passenger_detached_at = NULL" + where, ride))
                .hasStackTraceContaining("promo_code_redemptions_account_guard");
    }

    // ---------------------------------------------------------------- outils

    /** Par le bean tel que le module {@code account} l'appelle, dans une transaction. */
    private void erase(UUID account) {
        PassengerDataEraser eraser = erasers.stream()
                .filter(candidate -> candidate.module() == PassengerDataEraser.OwningModule.PRICING)
                .findFirst()
                .orElseThrow();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> eraser.erase(account));
    }

    private UUID estimate(UUID account, String role, String phone) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        jdbc.update("INSERT INTO fidju.price_estimates (id, fare_id, price_xof, discount_xof, amount_due_xof, pickup,"
                        + " dropoff, created_by_user_id, created_by_role, customer_phone, created_at, expires_at)"
                        + " SELECT ?, id, 500, 0, 500, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, ?, ?, ?, ?"
                        + " FROM fidju.fares WHERE effective_until IS NULL",
                id, account, role, phone, at(now), at(now.plusSeconds(300)));
        return id;
    }

    private void redemption(UUID rideId, UUID passengerId, UUID appliedBy, String role, String phone) {
        jdbc.update("INSERT INTO fidju.promo_code_redemptions (id, promo_code_id, ride_id, passenger_user_id,"
                        + " customer_phone, applied_by_user_id, applied_by_role, discount_xof, status, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, 100, 'APPLIED', ?)",
                UUID.randomUUID(), code, rideId, passengerId, phone, appliedBy, role, at(CREATED));
    }

    private String rows(String table, String condition) {
        return jdbc.queryForObject(
                "SELECT string_agg(to_jsonb(t)::text, ',' ORDER BY t.id) FROM fidju." + table + " t WHERE "
                        + condition,
                String.class);
    }

    /** Lignes d'un autre compte et saisies de l'opérateur, dans les quatre tables. */
    private String untouched() {
        return String.join(";",
                rows("price_estimates", "t.created_by_user_id <> '" + passenger + "'"),
                rows("promo_code_redemptions", "t.ride_id <> '" + ride + "'"),
                rows("promo_code_attempts", "t.user_id <> '" + passenger + "'"),
                rows("pricing_idempotent_requests", "t.caller_id <> '" + passenger + "'"));
    }

    private String state() {
        return ACCOUNT_TABLES.stream().map(table -> table + ":" + rows(table, "true")).toList().toString();
    }

    private static Object at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
