package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Recherche du compte, demandes de suppression reçues hors de l'app et suivi au back-office (L1-ACC-03, parties 2 et 3)
 * de bout en bout, avec une vraie base PostgreSQL et un faux Keycloak.
 *
 * <p><strong>Données de test fictives</strong> ; les délais sont des valeurs d'essai, pas des décisions.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.account.deletion.processing-delay-days=10",
    "fidju.account.deletion.response-delay-days=5"
})
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    AccountDeletionBackOfficeApiIntegrationTests.KeycloakAndClock.class
})
@ExtendWith(OutputCaptureExtension.class)
class AccountDeletionBackOfficeApiIntegrationTests {

    private static final String PATH = "/api/v1/admin/account-deletion-requests";
    private static final String LOOKUP = "/api/v1/admin/passenger-accounts/lookup";
    private static final String KEY = "Idempotency-Key";
    private static final Instant START = Instant.parse("2026-12-28T10:15:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class KeycloakAndClock {

        private final MutableClock clock = new MutableClock(START);

        @Bean
        @Primary
        ScriptedKeycloakAdmin backOfficeKeycloakAdmin() {
            return new ScriptedKeycloakAdmin(clock);
        }

        @Bean
        @Primary
        MutableClock backOfficeTestClock() {
            return clock;
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ScriptedKeycloakAdmin keycloak;

    @Autowired
    private MutableClock clock;

    @Autowired
    private AccountDeletionService service;

    private final List<UUID> passengers = new ArrayList<>();
    private final List<UUID> rides = new ArrayList<>();
    private final UUID support = UUID.randomUUID();
    private UUID passenger;
    private String phone;

    @BeforeEach
    void aPassenger() {
        keycloak.reset();
        clock.set(START);
        TestTablets.ensureRoleTablet(jdbc);
        passenger = newPassenger();
    }

    @AfterEach
    void cleanUp() {
        passengers.forEach(this::awaitDeliveries);
        for (UUID ride : rides) {
            jdbc.update("DELETE FROM fidju.ride_events WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
        }
        jdbc.update("DELETE FROM fidju.account_deletion_requests");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        passengers.forEach(id -> jdbc.update("DELETE FROM fidju.users WHERE id = ?", id));
        keycloak.reset();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "TABLET"})
    void otherRolesAreRefused(String role) throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                get(PATH), get(PATH + "/{id}", UUID.randomUUID()), create(passenger, "REF-1", START),
                lookup(phone))) {
            as(role, UUID.randomUUID(), request)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        assertThat(requests()).isZero();
        assertThat(enabled(passenger)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUPPORT", "ADMIN"})
    void theRequestDisablesTheAccountAndIsJournaledWithItsAuthor(String role, CapturedOutput output)
            throws Exception {
        String body = as(role, support, create(passenger, "TICKET#12/3", START.minus(Duration.ofDays(1))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(passenger.toString()))
                .andExpect(jsonPath("$.channel").value("EMAIL"))
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.requestReference").value("TICKET#12/3"))
                .andExpect(jsonPath("$.requestedBy.userId").value(support.toString()))
                .andExpect(jsonPath("$.requestedBy.role").value(role))
                .andExpect(jsonPath("$.requestedAt").value("2026-12-28T10:15:00Z"))
                .andExpect(jsonPath("$.receivedAt").value("2026-12-27T10:15:00Z"))
                .andExpect(jsonPath("$.erasureDueAt").value("2027-01-07T10:15:00Z"))
                .andExpect(jsonPath("$.responseDueAt").value("2027-01-01T10:15:00Z"))
                .andExpect(jsonPath("$.overdue").value(false))
                .andExpect(jsonPath("$.phoneNumberMasked")
                        .value("+221 " + phone.substring(4, 6) + " *** ** " + phone.substring(11)))
                .andReturn().getResponse().getContentAsString();
        assertThat(body)
                .contains("\"deactivatedAt\":null", "\"erasedAt\":null", "\"failure\":null")
                .doesNotContain(phone);
        assertThat(enabled(passenger)).isFalse();

        awaitDeliveries(passenger);
        assertThat(keycloak.isEnabled(passenger)).isFalse();
        assertThat(keycloak.logoutsOf(passenger)).isEqualTo(1);
        UUID requestId = UUID.fromString(JsonPath.read(body, "$.id"));
        as("SUPPORT", support, get(PATH + "/{id}", requestId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCOUNT_DISABLED"))
                .andExpect(jsonPath("$.deactivatedAt").value("2026-12-28T10:15:00Z"));
        assertThat(jdbc.queryForList(
                        "SELECT step || ':' || outcome || ':' || channel || ':' || request_reference"
                                + " FROM fidju.account_deletion_events WHERE user_id = ? AND actor_id = ?"
                                + " ORDER BY occurred_at, id",
                        String.class, passenger, support))
                .containsExactly("REQUEST:SUCCEEDED:EMAIL:TICKET#12/3", "DEACTIVATION:SUCCEEDED:EMAIL:TICKET#12/3");
        assertThat(output.getAll()).doesNotContain(phone);
    }

    @Test
    void theSameKeyReplaysAndAnotherBodyIsRefused() throws Exception {
        UUID key = UUID.randomUUID();
        String body = as("SUPPORT", support, create(passenger, "REF-1", START).header(KEY, key.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String replayed = as("SUPPORT", support, create(passenger, "REF-1", START).header(KEY, key.toString()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(replayed).isEqualTo(body);
        as("SUPPORT", support, create(passenger, "REF-2", START).header(KEY, key.toString()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        as("SUPPORT", support, create(passenger, "REF-1", START))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DELETION_IN_PROGRESS"));
        assertThat(requests()).isEqualTo(1);
    }

    @Test
    void anUnknownOrStaffAccountIsNotFound() throws Exception {
        UUID driver = newPassenger();
        jdbc.update("UPDATE fidju.users SET roles = CAST('{PASSENGER,DRIVER}' AS varchar(20)[]), first_name = 'Awa',"
                + " last_name = 'Démo' WHERE id = ?", driver);

        for (UUID target : List.of(UUID.randomUUID(), driver)) {
            as("SUPPORT", support, create(target, "REF-1", START))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        assertThat(requests()).isZero();
        assertThat(enabled(driver)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
        "RECHERCHE, ACCOUNT_DELETION_RIDE_IN_PROGRESS",
        "TERMINEE, ACCOUNT_DELETION_RIDE_UNPAID"
    })
    void aRideRefusesTheRequestAndTheRefusalIsJournaled(String rideStatus, String code) throws Exception {
        ride(rideStatus);

        as("SUPPORT", support, create(passenger, "REF-1", START))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(code));

        assertThat(requests()).isZero();
        assertThat(enabled(passenger)).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT outcome || ':' || reason || ':' || channel FROM fidju.account_deletion_events"
                                + " WHERE user_id = ? AND actor_id = ?",
                        String.class, passenger, support))
                .containsExactly("REFUSED:" + code + ":EMAIL");
    }

    @Test
    void anInvalidBodyIsRefusedAndNothingIsWritten() throws Exception {
        String valid = "\"userId\":\"" + passenger + "\",\"channel\":\"EMAIL\",\"requestReference\":\"R\","
                + "\"receivedAt\":\"2026-12-28T10:00:00Z\"";
        for (String[] invalid : new String[][] {
            {"userId", valid.replace(passenger.toString(), "1-2-3-4-5")},
            {"channel", valid.replace("EMAIL", "APP")},
            {"requestReference", valid.replace("\"R\"", "\"a@b.sn\"")},
            {"requestReference", valid.replace("\"R\"", "\"a b\"")},
            {"requestReference", valid.replace("\"R\"", "\"" + "a".repeat(65) + "\"")},
            {"receivedAt", valid.replace("10:00:00Z", "10:15:01Z")},
            {"receivedAt", valid.replace("2026-12-28T10:00:00Z", "hier")},
            {"receivedAt", valid.replace("2026-12-28T10:00:00Z", "-999999-01-01T00:00:00Z")}
        }) {
            as("SUPPORT", support, post(PATH).contentType(MediaType.APPLICATION_JSON).content("{" + invalid[1] + "}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.errors[0].field").value(invalid[0]));
        }
        assertThat(requests()).isZero();
        assertThat(enabled(passenger)).isTrue();
    }

    @Test
    void theListIsSortedFilteredAndPaginated() throws Exception {
        String older = id(as("SUPPORT", support, create(passenger, "REF-1", START)));
        awaitDeliveries(passenger);
        clock.advance(Duration.ofDays(2));
        UUID second = newPassenger();
        keycloak.failLogout(true);
        String newer = id(as("SUPPORT", support, create(second, "REF-2", START)));
        awaitDeliveries(second);

        String first = as("ADMIN", support, get(PATH).param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(newer))
                .andExpect(jsonPath("$.items[0].status").value("FAILED"))
                .andExpect(jsonPath("$.items[0].failure.step").value("DEACTIVATION"))
                .andExpect(jsonPath("$.items[0].failure.attempts").value(1))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(first, "$.nextCursor");
        as("ADMIN", support, get(PATH).param("limit", "1").param("cursor", cursor))
                .andExpect(jsonPath("$.items[0].id").value(older))
                .andExpect(jsonPath("$.nextCursor").value((Object) null));

        only(get(PATH).param("status", "FAILED"), newer);
        only(get(PATH).param("channel", "EMAIL").param("status", "ACCOUNT_DISABLED"), older);
        as("SUPPORT", support, get(PATH).param("channel", "APP")).andExpect(jsonPath("$.items.length()").value(0));

        // Échéance de la première demande passée d'une seconde.
        clock.set(START.plus(Duration.ofDays(10)).plusSeconds(1));
        only(get(PATH).param("overdue", "true"), older);
        only(get(PATH).param("overdue", "false"), newer);
    }

    /** Demande enregistrée sans délai (échéance vide), puis cœur redémarré avec un délai de 10 jours. */
    @Test
    void aRequestRegisteredBeforeTheDelayWasSetGetsItsDueDate() throws Exception {
        String request = id(as("SUPPORT", support, create(passenger, "REF-1", START)));
        awaitDeliveries(passenger);
        jdbc.update("UPDATE fidju.account_deletion_requests SET erasure_due_at = NULL");
        clock.set(START.plus(Duration.ofDays(10)).plusSeconds(1));
        as("SUPPORT", support, get(PATH).param("overdue", "true")).andExpect(jsonPath("$.items.length()").value(0));

        service.completeErasureDueDates();

        as("SUPPORT", support, get(PATH + "/{id}", request))
                .andExpect(jsonPath("$.erasureDueAt").value("2027-01-07T10:15:00Z"))
                .andExpect(jsonPath("$.overdue").value(true));
        only(get(PATH).param("overdue", "true"), request);
    }

    @Test
    void invalidParametersAndUnknownRequests() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                get(PATH).param("status", "X"), get(PATH).param("channel", "SMS"),
                get(PATH).param("limit", "101"), get(PATH).param("cursor", "abc"),
                get(PATH).param("overdue", "peut-etre"))) {
            as("SUPPORT", support, request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        for (String unknown : List.of(UUID.randomUUID().toString(), "abc")) {
            as("SUPPORT", support, get(PATH + "/{id}", unknown))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
    }

    /** Contraintes de V68 : chaque ligne ne s'écarte que sur un point d'une demande par courriel valide. */
    @ParameterizedTest
    @CsvSource({
        "PASSENGER, REF-1, 0, account_deletion_requests_origin_ck",
        "SUPPORT, a@b.sn, 0, account_deletion_requests_reference_ck",
        "SUPPORT, REF-1, 1, account_deletion_requests_received_ck"
    })
    void theDatabaseRefusesAnInconsistentEmailRequest(
            String role, String reference, int secondsAfterTheRequest, String constraint) {
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO fidju.account_deletion_requests (id, user_id, channel, status, request_reference,"
                                + " received_at, requested_by_id, requested_by_role, requested_at)"
                                + " VALUES (?, ?, 'EMAIL', 'RECEIVED', ?, ?, ?, ?, ?)",
                        UUID.randomUUID(), passenger, reference, at(START.plusSeconds(secondsAfterTheRequest)),
                        support, role, at(START)))
                .hasStackTraceContaining(constraint);
        assertThat(requests()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUPPORT", "ADMIN"})
    void theLookupReturnsTheAccountWithoutWritingAnything(String role, CapturedOutput output) throws Exception {
        UUID key = UUID.randomUUID();

        String body = as(role, support, lookup(phone).header(KEY, key.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(passenger.toString()))
                .andExpect(jsonPath("$.createdAt").value("2026-12-28T10:15:00Z"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andReturn().getResponse().getContentAsString();

        Map<String, Object> fields = JsonPath.read(body, "$");
        assertThat(fields.keySet())
                .containsExactlyInAnyOrder("userId", "createdAt", "enabled", "deletionBlocker", "activeDeletionRequestId");
        assertThat(fields.get("deletionBlocker")).isNull();
        assertThat(fields.get("activeDeletionRequestId")).isNull();
        // La clé est ignorée : rien n'est mémorisé, et elle peut servir à une autre recherche.
        UUID other = newPassenger();
        String otherPhone = phoneOf(other);
        as(role, support, lookup(otherPhone).header(KEY, key.toString()))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.userId").value(other.toString()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.account_idempotent_requests", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.account_deletion_events WHERE actor_id = ?", Integer.class, support))
                .isZero();
        assertThat(requests()).isZero();
        assertThat(enabled(passenger)).isTrue();
        assertThat(output.getAll())
                .contains("Recherche de compte passager par le compte " + support + " à 2026-12-28T10:15:00Z : compte "
                        + passenger + " trouvé.")
                .doesNotContain(phone, otherPhone, phone.substring(4));
    }

    @Test
    void theLookupGivesTheSameNotFoundForUnknownStaffAndErasedAccounts(CapturedOutput output) throws Exception {
        UUID driver = newPassenger();
        UUID passengerAndDriver = newPassenger();
        UUID agent = newPassenger();
        UUID erased = newPassenger();
        for (Object[] staff : new Object[][] {
            {driver, "{DRIVER}"}, {passengerAndDriver, "{PASSENGER,DRIVER}"}, {agent, "{SUPPORT}"}
        }) {
            jdbc.update("UPDATE fidju.users SET roles = CAST(? AS varchar(20)[]), first_name = 'Awa',"
                    + " last_name = 'Démo' WHERE id = ?", staff[1], staff[0]);
        }
        // L'effacement n'est pas encore réalisé : demande marquée effacée directement en base.
        as("SUPPORT", support, create(erased, "REF-1", START)).andExpect(status().isCreated());
        awaitDeliveries(erased);
        jdbc.update("UPDATE fidju.account_deletion_requests SET status = 'DATA_ERASED' WHERE user_id = ?", erased);
        String unknown = "+22170" + phone.substring(6);

        List<String> bodies = new ArrayList<>();
        for (String number : List.of(
                unknown, phoneOf(driver), phoneOf(passengerAndDriver), phoneOf(agent), phoneOf(erased))) {
            bodies.add(as("SUPPORT", support, lookup(number))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                    .andReturn().getResponse().getContentAsString());
            assertThat(output.getAll()).doesNotContain(number);
        }

        assertThat(bodies).containsOnly(bodies.get(0));
        assertThat(output.getAll()).contains(
                "Recherche de compte passager par le compte " + support + " à 2026-12-28T10:15:00Z : aucun compte trouvé.");
    }

    @ParameterizedTest
    @CsvSource({"RECHERCHE, RIDE_IN_PROGRESS", "TERMINEE, RIDE_UNPAID"})
    void theLookupTellsWhichRideWouldRefuseTheDeletion(String rideStatus, String blocker) throws Exception {
        ride(rideStatus);

        as("SUPPORT", support, lookup(phone))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deletionBlocker").value(blocker));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.account_deletion_events WHERE user_id = ?", Integer.class, passenger))
                .isZero();
    }

    @Test
    void theLookupShowsTheDeletionRequestInProgress() throws Exception {
        String request = id(as("SUPPORT", support, create(passenger, "REF-1", START)));

        as("SUPPORT", support, lookup(phone))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.activeDeletionRequestId").value(request));
    }

    @Test
    void theLookupRefusesAnInvalidNumberWithoutRepeatingIt(CapturedOutput output) throws Exception {
        for (String content : List.of(
                "{}", "{\"phoneNumber\":null}", "{\"phoneNumber\":\"771234567\"}",
                "{\"phoneNumber\":\"+221 77 123 45 67\"}")) {
            String body = as("SUPPORT", support,
                            post(LOOKUP).contentType(MediaType.APPLICATION_JSON).content(content))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.errors[0].field").value("phoneNumber"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain("771234567", "123 45");
        }
        as("SUPPORT", support, post(LOOKUP).contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(output.getAll()).doesNotContain("771234567", "77 123 45 67");
    }

    @Test
    void theLookupNeedsAToken() throws Exception {
        mvc.perform(lookup(phone))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    private static MockHttpServletRequestBuilder lookup(String number) {
        return post(LOOKUP).contentType(MediaType.APPLICATION_JSON).content("{\"phoneNumber\":\"" + number + "\"}");
    }

    private String phoneOf(UUID id) {
        return jdbc.queryForObject("SELECT phone_number FROM fidju.users WHERE id = ?", String.class, id);
    }

    private void only(MockHttpServletRequestBuilder request, String id) throws Exception {
        as("SUPPORT", support, request)
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id));
    }

    private static String id(ResultActions created) throws Exception {
        return JsonPath.read(
                created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private static MockHttpServletRequestBuilder create(UUID userId, String reference, Instant receivedAt) {
        return post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + userId
                + "\",\"channel\":\"EMAIL\",\"requestReference\":\"" + reference + "\",\"receivedAt\":\""
                + receivedAt + "\"}");
    }

    private ResultActions as(String role, UUID subject, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(subject.toString()).bearer()));
    }

    private UUID newPassenger() {
        String number = "+22176" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000));
        UUID id = keycloak.createUser(
                new KeycloakAdmin.NewKeycloakUser(UUID.randomUUID().toString(), null, null, null));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, roles, enabled, created_at, created_by_id, updated_at,"
                        + " updated_by_id) VALUES (?, ?, CAST('{PASSENGER}' AS varchar(20)[]), true, ?, ?, ?, ?)",
                id, number, at(START), id, at(START), id);
        passengers.add(id);
        if (phone == null) {
            phone = number;
        }
        return id;
    }

    private void ride(String rideStatus) {
        UUID id = UUID.randomUUID();
        rides.add(id);
        jdbc.update("INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, pickup_point,"
                        + " dropoff_point, fare_id, price_estimate_id, announced_price_xof, discount_xof,"
                        + " amount_due_xof, payment_method, created_at) VALUES (?, 'APP', ?, 2, 2, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, ?, 500, 0, 500, 'CASH', ?)",
                id, rideStatus, passenger, UUID.randomUUID(), UUID.randomUUID(), at(START));
        if (rideStatus.equals("TERMINEE")) {
            jdbc.update("INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_role,"
                            + " recorded_at) VALUES (?, ?, 2, 'EN_COURSE', 'TERMINEE', 'SYSTEM', ?)",
                    UUID.randomUUID(), id, at(START));
        }
    }

    private void awaitDeliveries(UUID userId) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE completion_date IS NULL"
                                + " AND serialized_event LIKE ?",
                        Integer.class, "%" + userId + "%"))
                .isZero());
    }

    private boolean enabled(UUID id) {
        return jdbc.queryForObject("SELECT enabled FROM fidju.users WHERE id = ?", Boolean.class, id);
    }

    private int requests() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.account_deletion_requests", Integer.class);
    }

    private static Object at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
