package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.notification.RecordingSmsGateway;

/**
 * {@code createRideShareLink} (L1-RID-04) de bout en bout : sécurité réelle, idempotence, base PostgreSQL et passerelle
 * SMS de test derrière la politique d'envoi. Données, numéros, adresse, texte et plafonds fictifs : aucune valeur
 * décidée.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.ride.share-link.url-template=https://suivi.example.test/{token}",
    "fidju.ride.share-link.max-links-per-ride=2",
    "fidju.ride.share-link.max-links-per-passenger=3",
    "fidju.ride.share-link.limit-window=1h",
    "fidju.notification.sms.share-link-text=Texte de test : {url}",
    "fidju.notification.sms.provider=reel-de-test",
    "fidju.notification.sms.allowed-numbers=+221700000042",
    "fidju.notification.sms.daily-cap=1000"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, RecordingSmsGateway.Config.class})
@ExtendWith(OutputCaptureExtension.class)
class RideShareLinkApiIntegrationTests {

    private static final String RECIPIENT = "+221700000042";
    /** Numéro absent de la liste fermée. */
    private static final String UNLISTED = "+221700000043";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private RecordingSmsGateway sms;

    @Autowired
    private RideShareLinkService service;

    @Autowired
    private RideShareLinkProperties configured;

    private UUID passenger;

    @BeforeEach
    @AfterEach
    void emptyTables() {
        // Les liens suivent leur course (ON DELETE CASCADE).
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        sms.reset();
        passenger = UUID.randomUUID();
    }

    @Test
    void theLinkIsValidTwoHoursAndSentBySmsWithoutKeepingTheNumber(CapturedOutput output) throws Exception {
        UUID ride = insertRide(passenger, "RECHERCHE");
        Instant before = Instant.now();

        String body = create(passenger, ride, UUID.randomUUID(), withPhone(RECIPIENT))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.smsSent").value(true))
                .andReturn().getResponse().getContentAsString();

        String token = JsonPath.read(body, "$.token");
        String url = JsonPath.read(body, "$.url");
        Instant expiresAt = Instant.parse(JsonPath.read(body, "$.expiresAt"));
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        assertThat(url).isEqualTo("https://suivi.example.test/" + token);
        assertThat(expiresAt).isBetween(
                before.plus(Duration.ofHours(2)).minusSeconds(1), Instant.now().plus(Duration.ofHours(2)));
        assertThat(sms.shareLinks())
                .containsExactly(new RecordingSmsGateway.Sent(RECIPIENT, "Texte de test : " + url));
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM fidju.ride_share_links");
        assertThat(row.keySet())
                .containsExactlyInAnyOrder("id", "ride_id", "token_hash", "created_at", "expires_at");
        assertThat((byte[]) row.get("token_hash"))
                .isEqualTo(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        assertThat(jdbc.queryForObject("SELECT response_body FROM fidju.ride_idempotent_requests", String.class))
                .contains(token)
                .doesNotContain("700000042");
        assertThat(output.getAll()).doesNotContain("700000042").doesNotContain(token);
    }

    @Test
    void withoutANumberNoSmsIsSent() throws Exception {
        create(passenger, insertRide(passenger, "RECHERCHE"), UUID.randomUUID(), null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.smsSent").value(false));
        assertThat(sms.shareLinks()).isEmpty();
    }

    @Test
    void anSmsThatDoesNotLeaveStillCreatesTheLink(CapturedOutput output) throws Exception {
        create(passenger, insertRide(passenger, "RECHERCHE"), UUID.randomUUID(), withPhone(UNLISTED))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.smsSent").value(false));

        assertLinks(1);
        assertThat(output.getAll()).doesNotContain("700000043");
    }

    @Test
    void aReplayCreatesNoSecondLinkAndSendsNoSecondSms() throws Exception {
        UUID ride = insertRide(passenger, "RECHERCHE");
        UUID key = UUID.randomUUID();
        String first = create(passenger, ride, key, withPhone(RECIPIENT))
                .andReturn().getResponse().getContentAsString();

        String second = create(passenger, ride, key, withPhone(RECIPIENT))
                .andExpect(status().isCreated())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat((String) JsonPath.read(second, "$.token")).isEqualTo(JsonPath.read(first, "$.token"));
        assertLinks(1);
        assertThat(sms.shareLinks()).hasSize(1);
        create(passenger, ride, key, null)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void onceTheLinkHasExpiredNoMemorisedResponseKeepsTheTokenNorTheUrl(CapturedOutput output) throws Exception {
        UUID ride = insertRide(passenger, "RECHERCHE");
        UUID key = UUID.randomUUID();
        String first = create(passenger, ride, key, withPhone(RECIPIENT))
                .andReturn().getResponse().getContentAsString();
        // Un refus mémorisé de la même opération, sans échéance : la passe le laisse tel quel.
        // Autre passager : une course terminée compte comme ouverte (rides_open_passenger_uk).
        UUID other = UUID.randomUUID();
        create(other, insertRide(other, "TERMINEE"), UUID.randomUUID(), null)
                .andExpect(status().isConflict());
        String token = JsonPath.read(first, "$.token");
        String url = JsonPath.read(first, "$.url");
        Instant expiresAt = Instant.parse(JsonPath.read(first, "$.expiresAt"));

        assertThat(erasureAt(expiresAt.minusMillis(1)).erase()).isZero();
        String replayedBefore = create(passenger, ride, key, withPhone(RECIPIENT))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertThat(replayedBefore).isEqualTo(first);
        assertThat(memorised()).contains(token, url);

        assertThat(erasureAt(expiresAt).erase()).isEqualTo(1);
        assertThat(erasureAt(expiresAt).erase()).isZero();

        assertThat(memorised()).doesNotContain(token).doesNotContain(url).contains("RIDE_NOT_ACTIVE");
        assertReplayWithoutToken(ride, key, first);
        assertThat(output.getAll()).doesNotContain(token);
    }

    /** Lien expiré mais réponse pas encore réécrite : le rejeu ne rend déjà plus le jeton. */
    @Test
    void aReplayAfterExpiryHidesTheTokenBeforeTheErasureRuns() throws Exception {
        UUID ride = insertRide(passenger, "RECHERCHE");
        UUID key = UUID.randomUUID();
        String first = create(passenger, ride, key, withPhone(RECIPIENT))
                .andReturn().getResponse().getContentAsString();
        String past = Instant.now().minusSeconds(1).toString();
        jdbc.update(
                "UPDATE fidju.ride_idempotent_requests SET response_body = CAST(jsonb_set("
                        + "CAST(response_body AS jsonb), '{expiresAt}', to_jsonb(CAST(? AS text))) AS text)"
                        + " WHERE caller_id = ? AND idempotency_key = ?",
                past,
                passenger,
                key);

        String expired = JsonPath.parse(first).set("$.expiresAt", past).jsonString();
        assertReplayWithoutToken(ride, key, expired);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TERMINEE", "PAYEE", "ANNULEE"})
    void aFinishedRideIsNotShared(String finished) throws Exception {
        create(passenger, insertRide(passenger, finished), UUID.randomUUID(), withPhone(RECIPIENT))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RIDE_NOT_ACTIVE"));

        assertLinks(0);
        assertThat(sms.shareLinks()).isEmpty();
    }

    /**
     * La création attend une autre création du même passager ; la course est close et validée pendant cette attente : le
     * statut contrôlé est celui lu après elle.
     */
    @ParameterizedTest
    @ValueSource(strings = {"TERMINEE", "ANNULEE"})
    void aRideClosedWhileTheCreationWaitsIsNotShared(String finished) throws Exception {
        UUID ride = insertRide(passenger, "RECHERCHE");

        ResultActions result = createWhileBlocked(
                ride,
                holder -> holder.queryForList(
                        "SELECT pg_advisory_xact_lock(?)", RideShareLinkService.passengerLockKey(passenger)),
                () -> close(TestDatabase.owner(), ride, finished));

        result.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("RIDE_NOT_ACTIVE"));
        assertLinks(0);
        assertThat(sms.shareLinks()).isEmpty();
    }

    /** Clôture écrite mais pas encore validée : la création attend le verrou de la course, puis la voit close. */
    @ParameterizedTest
    @ValueSource(strings = {"TERMINEE", "ANNULEE"})
    void aClosingNotYetCommittedIsAwaited(String finished) throws Exception {
        UUID ride = insertRide(passenger, "RECHERCHE");

        ResultActions result = createWhileBlocked(ride, holder -> close(holder, ride, finished), () -> {});

        result.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("RIDE_NOT_ACTIVE"));
        assertLinks(0);
        assertThat(sms.shareLinks()).isEmpty();
    }

    @Test
    void anUnknownRideAndAnotherPassengersRideGetTheSameAnswer() throws Exception {
        UUID others = insertRide(UUID.randomUUID(), "RECHERCHE");
        for (UUID ride : new UUID[] {others, UUID.randomUUID()}) {
            create(passenger, ride, UUID.randomUUID(), null)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                    .andExpect(jsonPath("$.detail").value("Course inconnue."));
        }
        assertLinks(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET"})
    void onlyPassengersShare(String role) throws Exception {
        UUID ride = insertRide(passenger, "RECHERCHE");
        mvc.perform(post(path(ride))
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden());
        assertLinks(0);
    }

    @Test
    void aTokenAndAKeyAreRequiredAndTheNumberIsValidated() throws Exception {
        UUID ride = insertRide(passenger, "RECHERCHE");
        mvc.perform(post(path(ride)).header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path(ride))
                        .header(HttpHeaders.AUTHORIZATION, bearer(passenger)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_MISSING"));
        create(passenger, ride, UUID.randomUUID(), withPhone("700000042"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("recipientPhone"));
        assertLinks(0);
    }

    @Test
    void theLimitsRefuseWithoutMemorisingTheRefusal() throws Exception {
        UUID ride = insertRide(passenger, "RECHERCHE");
        create(passenger, ride, UUID.randomUUID(), null).andExpect(status().isCreated());
        create(passenger, ride, UUID.randomUUID(), null).andExpect(status().isCreated());
        UUID key = UUID.randomUUID();

        create(passenger, ride, key, withPhone(RECIPIENT))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        assertLinks(2);
        assertThat(sms.shareLinks()).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.ride_idempotent_requests WHERE idempotency_key = ?",
                        Integer.class,
                        key))
                .isZero();
    }

    /** Plafond par passager : les liens de ses courses précédentes comptent. */
    @Test
    void thePassengerLimitSpansHisRides() throws Exception {
        UUID first = insertRide(passenger, "RECHERCHE");
        create(passenger, first, UUID.randomUUID(), null).andExpect(status().isCreated());
        create(passenger, first, UUID.randomUUID(), null).andExpect(status().isCreated());
        jdbc.update("UPDATE fidju.rides SET status = 'PAYEE' WHERE id = ?", first);
        UUID second = insertRide(passenger, "RECHERCHE");
        create(passenger, second, UUID.randomUUID(), null).andExpect(status().isCreated());

        create(passenger, second, UUID.randomUUID(), null).andExpect(status().isTooManyRequests());
    }

    /**
     * Partage fermé, une propriété manquante à la fois : {@code 429} sans {@code Retry-After}, ni lien, ni SMS, ni réponse
     * mémorisée ; la même clé, une fois le partage ouvert, est traitée comme neuve. La configuration du service est
     * remplacée le temps du test, pour fermer puis ouvrir dans le même contexte.
     */
    @ParameterizedTest(name = "sans {0}")
    @ValueSource(strings = {"url-template", "max-links-per-ride", "max-links-per-passenger", "limit-window"})
    void whileSharingIsClosedNothingIsCreatedSentNorMemorised(String property) throws Exception {
        UUID ride = insertRide(passenger, "RECHERCHE");
        UUID key = UUID.randomUUID();
        RideShareLinkProperties closed = without(property);
        assertThat(closed.missing()).containsExactly("fidju.ride.share-link." + property);

        ReflectionTestUtils.setField(service, "properties", closed);
        try {
            create(passenger, ride, key, withPhone(RECIPIENT))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
                    .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

            assertLinks(0);
            assertThat(sms.shareLinks()).isEmpty();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_idempotent_requests", Integer.class))
                    .isZero();
        } finally {
            ReflectionTestUtils.setField(service, "properties", configured);
        }

        create(passenger, ride, key, withPhone(RECIPIENT))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.smsSent").value(true));
        assertLinks(1);
        assertThat(sms.shareLinks()).hasSize(1);
    }

    // ---------------------------------------------------------------- outils

    /** Rejeu d'un lien expiré : mêmes code, échéance et {@code smsSent}, jeton remplacé, ni second lien ni second SMS. */
    private void assertReplayWithoutToken(UUID ride, UUID key, String first) throws Exception {
        String token = JsonPath.read(first, "$.token");
        create(passenger, ride, key, withPhone(RECIPIENT))
                .andExpect(status().isCreated())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.token").value(RideShareLinkResponseErasure.ERASED_TOKEN))
                .andExpect(jsonPath("$.url")
                        .value("https://suivi.example.test/" + RideShareLinkResponseErasure.ERASED_TOKEN))
                .andExpect(jsonPath("$.expiresAt").value((String) JsonPath.read(first, "$.expiresAt")))
                .andExpect(jsonPath("$.smsSent").value(true))
                .andExpect(content().string(not(containsString(token))));
        assertLinks(1);
        assertThat(sms.shareLinks()).hasSize(1);
    }

    private RideShareLinkResponseErasure erasureAt(Instant now) {
        return new RideShareLinkResponseErasure(
                namedJdbc,
                Clock.fixed(now, ZoneOffset.UTC),
                new RideShareLinkErasureScheduleProperties(Duration.ofMinutes(1)));
    }

    /** Toutes les lignes mémorisées, toutes colonnes. */
    private String memorised() {
        return jdbc.queryForList("SELECT * FROM fidju.ride_idempotent_requests").toString();
    }

    /**
     * Lance une création pendant qu'une autre transaction détient un verrou : {@code lock} le prend, puis, une fois la
     * création en attente dans la base, {@code meanwhile} s'exécute et la transaction est validée.
     */
    private ResultActions createWhileBlocked(UUID ride, Consumer<JdbcTemplate> lock, Runnable meanwhile)
            throws Exception {
        PostgreSQLContainer<?> db = TestDatabase.container();
        SingleConnectionDataSource connection = new SingleConnectionDataSource(
                db.getJdbcUrl(), TestDatabase.MIGRATION_USER, TestDatabase.MIGRATION_PASSWORD, true);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            TransactionTemplate holder = new TransactionTemplate(new DataSourceTransactionManager(connection));
            Future<ResultActions> creation = holder.execute(tx -> {
                JdbcTemplate held = new JdbcTemplate(connection);
                lock.accept(held);
                Integer pid = held.queryForObject("SELECT pg_backend_pid()", Integer.class);
                Future<ResultActions> pending =
                        executor.submit(() -> create(passenger, ride, UUID.randomUUID(), withPhone(RECIPIENT)));
                awaitBlockedBy(pid, pending);
                meanwhile.run();
                return pending;
            });
            return creation.get(30, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
            connection.destroy();
        }
    }

    /** Attend qu'une autre session de la base soit bloquée par la session {@code pid}. */
    private static void awaitBlockedBy(int pid, Future<?> pending) {
        JdbcTemplate observer = TestDatabase.owner();
        Instant deadline = Instant.now().plusSeconds(30);
        while (observer.queryForObject(
                        "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                        Integer.class,
                        pid)
                == 0) {
            assertThat(pending.isDone()).as("la création devait attendre le verrou").isFalse();
            assertThat(Instant.now()).isBefore(deadline);
            Thread.onSpinWait();
        }
    }

    private static void close(JdbcTemplate database, UUID ride, String finished) {
        if (finished.equals("ANNULEE")) {
            database.update(
                    "UPDATE fidju.rides SET status = 'ANNULEE', cancelled_at = created_at,"
                            + " cancelled_by_user_id = ?, cancelled_by_role = 'OPERATOR',"
                            + " cancellation_reason = 'Motif fictif', cancelled_from_status = 'RECHERCHE' WHERE id = ?",
                    UUID.randomUUID(),
                    ride);
        } else {
            database.update("UPDATE fidju.rides SET status = ? WHERE id = ?", finished, ride);
        }
    }

    /** La configuration des tests, privée d'une propriété. */
    private RideShareLinkProperties without(String property) {
        return new RideShareLinkProperties(
                configured.validity(),
                property.equals("url-template") ? null : configured.urlTemplate(),
                property.equals("max-links-per-ride") ? null : configured.maxLinksPerRide(),
                property.equals("max-links-per-passenger") ? null : configured.maxLinksPerPassenger(),
                property.equals("limit-window") ? null : configured.limitWindow(),
                configured.afterRideEnd());
    }

    /** Course d'app écrite directement ; une course annulée porte son annulation (rides_cancellation_ck). */
    private UUID insertRide(UUID owner, String status) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, pickup_point,"
                        + " dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, created_at) VALUES (?, 'APP', ?, 1, 1, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', now())",
                id,
                cancelled ? "RECHERCHE" : status,
                owner,
                fare);
        if (cancelled) {
            close(jdbc, id, status);
        }
        return id;
    }

    private void assertLinks(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_share_links", Integer.class))
                .isEqualTo(expected);
    }

    private static String path(UUID ride) {
        return "/api/v1/rides/" + ride + "/share-links";
    }

    private static String withPhone(String phone) {
        return "{\"recipientPhone\":\"" + phone + "\"}";
    }

    private static String bearer(UUID subject) {
        return TestTokens.tokenFor("PASSENGER").subject(subject.toString()).bearer();
    }

    private ResultActions create(UUID caller, UUID ride, UUID key, String body) throws Exception {
        var request = post(path(ride))
                .header(HttpHeaders.AUTHORIZATION, bearer(caller))
                .header("Idempotency-Key", key.toString());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request);
    }
}
