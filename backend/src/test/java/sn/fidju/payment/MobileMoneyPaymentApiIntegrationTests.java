package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * {@code initiateMobileMoneyPayment} de bout en bout (L1-PAY-02) : sécurité réelle, idempotence, vraie base PostgreSQL
 * (Testcontainers) et adaptateur HTTP de Wave face à un serveur local. Données fictives.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    MobileMoneyPaymentApiIntegrationTests.LocalWave.class
})
class MobileMoneyPaymentApiIntegrationTests {

    private static final String KEY = "Idempotency-Key";
    private static final String PATH = "/api/v1/payments/mobile-money";
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-000000000ae1");
    private static final UUID TABLET = UUID.fromString("0190d0a0-0000-7000-8000-000000000af1");

    private static final AtomicInteger CALLS = new AtomicInteger();
    private static volatile int waveStatus = 200;
    private static volatile long waveDelayMillis;
    /** Fin du corps rendu par Wave, après l'adresse : vide, aucune expiration. */
    private static volatile String waveExpiry = "";
    private static final HttpServer WAVE = startWave();

    @TestConfiguration(proxyBeanMethods = false)
    static class LocalWave {

        @Bean
        @Primary
        WaveCheckoutGateway localWaveCheckoutGateway() {
            return new HttpWaveCheckoutGateway(new WaveCheckoutProperties(
                    "wave",
                    "http://127.0.0.1:" + WAVE.getAddress().getPort(),
                    "fausse-cle",
                    "https://exemple.invalid/succes",
                    "https://exemple.invalid/echec",
                    Duration.ofSeconds(1),
                    Duration.ofSeconds(1),
                    Duration.ofMinutes(30)));
        }
    }

    private static HttpServer startWave() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool(runnable -> {
                Thread thread = new Thread(runnable);
                thread.setDaemon(true);
                return thread;
            }));
            server.createContext("/", exchange -> {
                exchange.getRequestBody().readAllBytes();
                int call = CALLS.incrementAndGet();
                try {
                    Thread.sleep(waveDelayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                byte[] body = ("{\"id\":\"cos-" + UUID.randomUUID()
                                + "\",\"wave_launch_url\":\"https://pay.wave.invalid/c/" + call + "\""
                                + waveExpiry + "}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(waveStatus, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID passenger;
    private UUID driver;
    private UUID shift;

    @BeforeEach
    void oneDriverOnShift() {
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        sn.fidju.TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        sn.fidju.TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update("INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km,"
                + " status, created_at) VALUES (?, 'ZG-901', '9', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                VEHICLE);
        TestTablets.insert(jdbc, TABLET, VEHICLE);
        passenger = UUID.randomUUID();
        driver = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update("INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                + " VALUES (?, ?, ?, 'OPEN', '2026-12-28T06:00:00Z', 1000)", shift, driver, VEHICLE);
        CALLS.set(0);
        waveStatus = 200;
        waveDelayMillis = 0;
        waveExpiry = "";
    }

    @AfterEach
    void leaveNoRideNorPayment() {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyTables();
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
    }

    @Test
    void thePassengerGetsAPendingPaymentOfTheAmountDueAndTheRideShowsIt() throws Exception {
        UUID ride = insertRide("TERMINEE", 100);

        initiate(ride, UUID.randomUUID())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.method").value("WAVE"))
                .andExpect(jsonPath("$.channel").value("ONLINE_CHECKOUT"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.amountXof").value(400))
                .andExpect(jsonPath("$.checkoutUrl").value("https://pay.wave.invalid/c/1"))
                .andExpect(jsonPath("$.providerReference").isString())
                .andExpect(jsonPath("$.completedAt").value(nullValue()));

        assertThat(jdbc.queryForObject(
                        "SELECT status = 'TERMINEE' AND payment_status = 'PENDING' AND revision = 2 AND version = 1"
                                + " AND last_payment_id = (SELECT id FROM fidju.payments WHERE ride_id = rides.id)"
                                + " FROM fidju.rides WHERE id = ?",
                        Boolean.class,
                        ride))
                .isTrue();
        mvc.perform(get("/api/v1/rides/" + ride).header(HttpHeaders.AUTHORIZATION, bearer(passenger)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("PENDING"));
    }

    @Test
    void theExpiryGivenByWaveIsKeptAsIs() throws Exception {
        UUID ride = insertRide("TERMINEE", 0);
        waveExpiry = ",\"when_expires\":\"2030-01-01T12:34:56Z\"";

        initiate(ride, UUID.randomUUID())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.expiresAt").value("2030-01-01T12:34:56Z"));

        assertThat(jdbc.queryForObject(
                        "SELECT expires_at = timestamptz '2030-01-01T12:34:56Z' FROM fidju.payments WHERE ride_id = ?",
                        Boolean.class,
                        ride))
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"when_expires\":\"demain\""})
    void aMissingOrUnreadableExpiryIsReplacedByTheDefaultTtl(String expiry) throws Exception {
        UUID ride = insertRide("TERMINEE", 0);
        waveExpiry = expiry;

        initiate(ride, UUID.randomUUID())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.expiresAt").isString());

        assertThat(jdbc.queryForObject(
                        "SELECT expires_at = created_at + interval '30 minutes' FROM fidju.payments WHERE ride_id = ?",
                        Boolean.class,
                        ride))
                .isTrue();
    }

    @Test
    void theDatabaseRefusesAPendingOnlinePaymentWithoutExpiry() throws Exception {
        UUID ride = insertRide("TERMINEE", 0);
        initiate(ride, UUID.randomUUID()).andExpect(status().isCreated());

        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.payments SET expires_at = NULL WHERE ride_id = ?", ride))
                .hasMessageContaining("payments_online_pending_expiry_ck");
    }

    @Test
    void theSameKeyReplaysWithoutCallingWaveAgain() throws Exception {
        UUID ride = insertRide("TERMINEE", 0);
        UUID key = UUID.randomUUID();

        initiate(ride, key).andExpect(status().isCreated());
        initiate(ride, key)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.checkoutUrl").value("https://pay.wave.invalid/c/1"));
        assertThat(jdbc.queryForObject("SELECT response_body FROM fidju.payment_idempotent_requests", String.class))
                .doesNotContain("pay.wave.invalid");

        assertThat(CALLS.get()).isEqualTo(1);
        assertThat(payments(ride)).isEqualTo(1);
    }

    @Test
    void aSecondRequestWhileOneIsPendingIsRefused() throws Exception {
        UUID ride = insertRide("TERMINEE", 0);

        initiate(ride, UUID.randomUUID()).andExpect(status().isCreated());
        initiate(ride, UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_IN_PROGRESS"));

        assertThat(CALLS.get()).isEqualTo(1);
    }

    @Test
    void anExpiredSessionIsMarkedExpiredAndReplaced() throws Exception {
        UUID ride = insertRide("TERMINEE", 0);
        initiate(ride, UUID.randomUUID()).andExpect(status().isCreated());
        jdbc.update("UPDATE fidju.payments SET expires_at = now() - interval '1 minute' WHERE ride_id = ?", ride);

        initiate(ride, UUID.randomUUID()).andExpect(status().isCreated());

        assertThat(jdbc.queryForList(
                        "SELECT status || ':' || revision || ':' || (checkout_url IS NULL) FROM fidju.payments"
                                + " WHERE ride_id = ? ORDER BY created_at, id",
                        String.class,
                        ride))
                .containsExactly("EXPIRED:2:true", "PENDING:1:false");
    }

    @ParameterizedTest
    @CsvSource({"200, 3000", "400, 0", "500, 0"})
    void aProviderFailureWritesAndMemorisesNothing(int providerStatus, long delay) throws Exception {
        UUID ride = insertRide("TERMINEE", 0);
        UUID key = UUID.randomUUID();
        waveStatus = providerStatus;
        waveDelayMillis = delay;

        initiate(ride, key)
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("PAYMENT_PROVIDER_ERROR"));

        assertThat(payments(ride)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payment_idempotent_requests", Integer.class))
                .isZero();
        waveStatus = 200;
        waveDelayMillis = 0;
        initiate(ride, key).andExpect(status().isCreated());
    }

    @ParameterizedTest
    @CsvSource({"EN_COURSE, PAYMENT_NOT_ALLOWED_IN_STATUS", "PAYEE, PAYMENT_ALREADY_COMPLETED"})
    void onlyAFinishedUnpaidRideCanBePaid(String rideStatus, String code) throws Exception {
        UUID ride = insertRide(rideStatus, 0);

        initiate(ride, UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(code));

        assertThat(CALLS.get()).isZero();
    }

    @Test
    void anotherPassengerSeesNoRide() throws Exception {
        UUID ride = insertRide("TERMINEE", 0);

        mvc.perform(request(ride, "WAVE", UUID.randomUUID(), bearer(UUID.randomUUID())))
                .andExpect(status().isNotFound());

        assertThat(CALLS.get()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void onlyAPassengerMayInitiate(String role) throws Exception {
        UUID ride = insertRide("TERMINEE", 0);
        String token = role.equals("DRIVER")
                ? TestTokens.driverOn(TABLET).subject(driver.toString()).bearer()
                : TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer();

        mvc.perform(request(ride, "WAVE", UUID.randomUUID(), token)).andExpect(status().isForbidden());

        assertThat(payments(ride)).isZero();
    }

    @Test
    void orangeMoneyIsNotOpen() throws Exception {
        UUID ride = insertRide("TERMINEE", 0);

        mvc.perform(request(ride, "ORANGE_MONEY", UUID.randomUUID(), bearer(passenger)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PAYMENT_PROVIDER_NOT_AVAILABLE"));
    }

    @Test
    void cashCancelsThePendingWavePayment() throws Exception {
        UUID ride = insertRide("TERMINEE", 0);
        initiate(ride, UUID.randomUUID()).andExpect(status().isCreated());

        mvc.perform(post("/api/v1/payments/cash")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(TABLET).subject(driver.toString()).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rideId\":\"" + ride + "\",\"amountXof\":500}"))
                .andExpect(status().isCreated());

        assertThat(jdbc.queryForList(
                        "SELECT method || ':' || status || ':' || (checkout_url IS NULL) FROM fidju.payments"
                                + " WHERE ride_id = ? ORDER BY created_at, id",
                        String.class,
                        ride))
                .containsExactly("WAVE:CANCELLED:true", "CASH:SUCCEEDED:true");
        initiate(ride, UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_ALREADY_COMPLETED"));
    }

    @Test
    void aReplayAfterCashCollectionCarriesNoPaymentLink() throws Exception {
        UUID ride = insertRide("TERMINEE", 0);
        UUID key = UUID.randomUUID();
        initiate(ride, key).andExpect(status().isCreated());
        mvc.perform(post("/api/v1/payments/cash")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(TABLET).subject(driver.toString()).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rideId\":\"" + ride + "\",\"amountXof\":500}"))
                .andExpect(status().isCreated());

        initiate(ride, key)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.checkoutUrl").value(nullValue()));

        assertThat(CALLS.get()).isEqualTo(1);
    }

    @Test
    void aRideWithNothingDueNeverReachesWave() throws Exception {
        UUID ride = insertRide("TERMINEE", 500);

        initiate(ride, UUID.randomUUID())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_NOT_ALLOWED_IN_STATUS"));

        assertThat(CALLS.get()).isZero();
        assertThat(payments(ride)).isZero();
    }

    private ResultActions initiate(UUID ride, UUID key) throws Exception {
        return mvc.perform(request(ride, "WAVE", key, bearer(passenger)));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(
            UUID ride, String provider, UUID key, String token) {
        return post(PATH)
                .header(HttpHeaders.AUTHORIZATION, token)
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rideId\":\"" + ride + "\",\"provider\":\"" + provider + "\"}");
    }

    private static String bearer(UUID subject) {
        return TestTokens.tokenFor("PASSENGER").subject(subject.toString()).bearer();
    }

    private int payments(UUID ride) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.payments WHERE ride_id = ?", Integer.class, ride);
    }

    /** Course de l'app du passager, prix annoncé 500 XOF, mode prévu Wave. */
    private UUID insertRide(String status, long discount) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at, started_at) VALUES (?, 'APP',"
                        + " ?, 1, 1, ?, ?, ?, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, ?, ?, 'WAVE', ?, ?, now(),"
                        + " now())",
                id,
                status,
                driver,
                VEHICLE,
                shift,
                fare,
                discount,
                500 - discount,
                UUID.randomUUID(),
                passenger);
        return id;
    }
}
