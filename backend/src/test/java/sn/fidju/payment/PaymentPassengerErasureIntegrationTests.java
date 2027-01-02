package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.PassengerDataEraser;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Effacement à l'échéance des données d'un compte passager tenues par le module Paiement (L1-ACC-03,
 * {@link PaymentPassengerDataEraser}), sur la vraie base PostgreSQL (Testcontainers), sous le rôle {@code fidju_app}.
 * L'échéance et l'interrupteur sont portés par le module Comptes ({@code PassengerErasureIntegrationTests}).
 *
 * <p><strong>Données de test fictives</strong> : lieux et identifiants inventés.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class PaymentPassengerErasureIntegrationTests {

    private static final String CREATED = "2026-12-01T08:00:00Z";
    private static final UUID VEHICLE = UUID.randomUUID();

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private List<PassengerDataEraser> erasers;

    private final UUID passenger = UUID.randomUUID();
    private final UUID otherPassenger = UUID.randomUUID();
    private final UUID driver = UUID.randomUUID();
    private final UUID shift = UUID.randomUUID();
    private UUID ride;
    private UUID otherRide;
    /** Paiement dont le passager est l'auteur (admis par le schéma depuis V21). */
    private UUID ownPayment;

    @BeforeEach
    void seed() {
        emptyTables();
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-902', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                VEHICLE);
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-12-01T06:00:00Z', 1000)",
                shift, driver, VEHICLE);
        ride = ride(passenger);
        otherRide = ride(otherPassenger);

        ownPayment = payment(ride, "SUCCEEDED", passenger, "PASSENGER");
        // Espèces saisies par le chauffeur, et paiement Wave en ligne sans auteur : course du passager.
        cash(ride);
        payment(ride, "FAILED", null, null);
        payment(otherRide, "SUCCEEDED", otherPassenger, "PASSENGER");

        jdbc.update("INSERT INTO fidju.payment_receipts (id, ride_id, payment_id, payment_method,"
                        + " announced_price_xof, discount_xof, amount_paid_xof, paid_at, issued_at)"
                        + " VALUES (?, ?, ?, 'WAVE', 500, 0, 500, ?::timestamptz, ?::timestamptz)",
                UUID.randomUUID(), ride, ownPayment, CREATED, CREATED);
        remember(passenger);
        remember(otherPassenger);
        remember(driver);
    }

    @AfterEach
    void emptyTables() {
        JdbcTemplate owner = TestDatabase.owner();
        owner.update("DELETE FROM fidju.payment_receipts");
        owner.update("DELETE FROM fidju.payments");
        owner.update("DELETE FROM fidju.payment_idempotent_requests");
        owner.update("DELETE FROM fidju.rides WHERE shift_id = ?", shift);
        owner.update("DELETE FROM fidju.shifts WHERE id = ?", shift);
        owner.update("DELETE FROM fidju.vehicles WHERE id = ?", VEHICLE);
    }

    @Test
    void theAccountLeavesThePaymentsAndTheAccountingStays() {
        String amounts = accounting();
        String others = untouched();
        String receipts = rows("payment_receipts", "true");

        erase(passenger);

        assertThat(jdbc.queryForMap(
                        "SELECT recorded_by_user_id, recorded_by_role, passenger_detached_at IS NOT NULL AS detached,"
                                + " revision FROM fidju.payments WHERE id = ?",
                        ownPayment))
                .containsEntry("recorded_by_user_id", null)
                .containsEntry("recorded_by_role", "PASSENGER")
                .containsEntry("detached", true)
                .containsEntry("revision", 2L);
        assertThat(rows("payments", "to_jsonb(t)::text LIKE '%" + passenger + "%'")).isNull();
        assertThat(rows("payment_idempotent_requests", "t.caller_id = '" + passenger + "'")).isNull();
        assertThat(accounting()).isEqualTo(amounts);
        assertThat(rows("payment_receipts", "true")).isEqualTo(receipts);
        assertThat(untouched()).isEqualTo(others);
    }

    @Test
    void aDetachedPaymentIsStillServedWithoutTheAccount() throws Exception {
        erase(passenger);

        mvc.perform(get("/api/v1/payments/" + ownPayment)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("SUPPORT").subject(UUID.randomUUID().toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amountXof").value(500))
                .andExpect(jsonPath("$.recordedBy.role").value("PASSENGER"))
                .andExpect(jsonPath("$.recordedBy.userId").doesNotExist());
    }

    @Test
    void anAccountWithoutAnyPaymentDataChangesNothing() {
        String state = state();

        erase(UUID.randomUUID());

        assertThat(state()).isEqualTo(state);
    }

    @Test
    void aSecondErasureChangesNothing() {
        erase(passenger);
        String state = state();

        erase(passenger);

        assertThat(state()).isEqualTo(state);
    }

    @Test
    void aRolledBackErasureLeavesEverything() {
        String state = state();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            eraser().erase(passenger);
            status.setRollbackOnly();
        });

        assertThat(state()).isEqualTo(state);
    }

    @Test
    void theAccountOfAPaymentCanOnlyBeRemoved() {
        String update = "UPDATE fidju.payments SET ";
        String where = " WHERE id = ?";
        assertThatThrownBy(() -> jdbc.update(update + "recorded_by_user_id = ?" + where, otherPassenger, ownPayment))
                .hasStackTraceContaining("payments_account_guard");
        assertThatThrownBy(() -> jdbc.update(update + "recorded_by_user_id = NULL" + where, ownPayment))
                .hasStackTraceContaining("payments_account_guard");
        // Des espèces saisies par le chauffeur ne se détachent pas : la contrainte garde leur auteur.
        assertThatThrownBy(() -> jdbc.update(update + "recorded_by_user_id = NULL, passenger_detached_at = now()"
                        + " WHERE method = 'CASH'"))
                .hasStackTraceContaining("payments_");

        erase(passenger);

        assertThatThrownBy(() -> jdbc.update(update + "recorded_by_user_id = ?" + where, passenger, ownPayment))
                .hasStackTraceContaining("payments_account_guard");
        assertThatThrownBy(() -> jdbc.update(update + "passenger_detached_at = NULL" + where, ownPayment))
                .hasStackTraceContaining("payments_account_guard");
    }

    // ---------------------------------------------------------------- outils

    /** Par le bean tel que le module {@code account} l'appelle, dans une transaction. */
    private void erase(UUID account) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> eraser().erase(account));
    }

    private PassengerDataEraser eraser() {
        return erasers.stream()
                .filter(candidate -> candidate.module() == PassengerDataEraser.OwningModule.PAYMENT)
                .findFirst()
                .orElseThrow();
    }

    private UUID ride(UUID account) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, driver_id, vehicle_id,"
                        + " shift_id, pickup_point, dropoff_point, fare_id, price_estimate_id, announced_price_xof,"
                        + " discount_xof, amount_due_xof, payment_method, created_at)"
                        + " SELECT ?, 'APP', 'TERMINEE', 1, 1, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, id, ?, 500, 0, 500, 'CASH',"
                        + " ?::timestamptz FROM fidju.fares WHERE effective_until IS NULL",
                id, account, driver, VEHICLE, shift, UUID.randomUUID(), CREATED);
        return id;
    }

    private UUID payment(UUID rideId, String state, UUID author, String role) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, channel, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, recorded_by_user_id, recorded_by_role, created_at,"
                        + " completed_at, failure_reason) VALUES (?, ?, ?, 'WAVE', 'ONLINE_CHECKOUT', ?, 1, 500, 500,"
                        + " 500, ?, ?, ?::timestamptz, ?::timestamptz, ?)",
                id, rideId, shift, state, author, role, CREATED, CREATED,
                "FAILED".equals(state) ? "PROVIDER_ERROR" : null);
        return id;
    }

    private void cash(UUID rideId) {
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, recorded_by_user_id, recorded_by_role, created_at,"
                        + " completed_at) VALUES (?, ?, ?, 'CASH', 'SUCCEEDED', 1, 500, 500, 500, ?, 'DRIVER',"
                        + " ?::timestamptz, ?::timestamptz)",
                UUID.randomUUID(), rideId, shift, driver, CREATED, CREATED);
    }

    private void remember(UUID caller) {
        jdbc.update("INSERT INTO fidju.payment_idempotent_requests (id, caller_id, idempotency_key, operation,"
                        + " request_hash, response_status, response_body, created_at)"
                        + " VALUES (?, ?, ?, 'recordCashPayment', decode(repeat('00', 32), 'hex'), 201, '{}',"
                        + " ?::timestamptz)",
                UUID.randomUUID(), caller, UUID.randomUUID(), CREATED);
    }

    private String rows(String table, String condition) {
        return jdbc.queryForObject(
                "SELECT string_agg(to_jsonb(t)::text, ',' ORDER BY t.id) FROM fidju." + table + " t WHERE "
                        + condition,
                String.class);
    }

    /** Ce que la pièce comptable garde, pour tous les paiements. */
    private String accounting() {
        return jdbc.queryForObject(
                "SELECT string_agg(concat_ws('|', id, ride_id, shift_id, method, channel, status, amount_xof,"
                        + " announced_price_xof, amount_due_xof, refunded_amount_xof, recorded_by_role, created_at,"
                        + " completed_at), ',' ORDER BY id) FROM fidju.payments",
                String.class);
    }

    /** Paiements dont le passager n'est pas l'auteur, et réponses mémorisées des autres appelants. */
    private String untouched() {
        return rows("payments", "t.id <> '" + ownPayment + "'") + ";"
                + rows("payment_idempotent_requests", "t.caller_id <> '" + passenger + "'");
    }

    private String state() {
        return rows("payments", "true") + ";" + rows("payment_idempotent_requests", "true") + ";"
                + rows("payment_receipts", "true");
    }
}
