package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Remise de caisse, partie 2 (L1-DRV-02, ADR 0012) de bout en bout dans le cœur, sur la vraie base PostgreSQL
 * (Testcontainers) et avec les contrôles réels de la sécurité : validation par le gestionnaire
 * ({@code validateCashHandover}), journal de la validation ({@code cash_handover_validations}), recalcul de la remise à
 * un encaissement en espèces arrivé après la fermeture du service (vraie route {@code recordCashPayment}) et refus d'un
 * encaissement après la validation ({@code 409 CASH_HANDOVER_ALREADY_VALIDATED}), y compris quand l'encaissement attend
 * le verrou d'une fermeture ou d'une validation en cours.
 *
 * <p>Chaque test part de tables de courses, de paiements et de remises vides, avec deux véhicules actifs et leurs
 * tablettes, et un service ouvert du chauffeur A sur V1 ; il laisse ces tables vides.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, commentaires et motifs
 * inventés qui ne désignent personne.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class CashHandoverValidationApiIntegrationTests {

    private static final String HANDOVERS = "/api/v1/cash-handovers";
    private static final String SHIFTS = "/api/v1/driver/shifts";
    private static final String CASH = "/api/v1/payments/cash";
    private static final String KEY = "Idempotency-Key";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    /** Attente maximale de la fin d'une livraison asynchrone des événements de course, ou d'un verrou. */
    private static final Duration WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000ae1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-000000000ae2");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-000000000af1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-000000000af2");

    private static final String COMMENT = "Commentaire fictif de remise 9Z";
    private static final String REASON = "Motif fictif d'encaissement 9Y";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    private UUID driverA;
    private UUID shiftA;
    private UUID manager;

    @BeforeEach
    void oneDriverOnShift() {
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-A01");
        insertVehicle(V2, "ZG-A02");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        TestTablets.ensureRoleTablet(jdbc);
        driverA = UUID.randomUUID();
        manager = UUID.randomUUID();
        shiftA = insertOpenShift(driverA, V1);
    }

    @AfterEach
    void leaveNoRidePaymentNorHandover() {
        // Les écouteurs des événements de course tournent dans un autre fil : leurs livraisons sont terminées avant de
        // vider les tables.
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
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
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        // Le journal référence les remises, qui référencent les services : supprimés dans cet ordre.
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
    }

    // ---------------------------------------------------------------- validation

    /**
     * Validation sans écart : 200 et la remise validée (schéma {@code CashHandover}), valideur et heure de validation ;
     * une ligne du journal avec qui, quand, montant attendu, montant remis, écart ; journal applicatif sans montant.
     */
    @Test
    void theManagerValidatesAHandoverWithoutDiscrepancy(CapturedOutput output) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, 100);
        pay(ride, 400, null).andExpect(status().isCreated());
        String handover = closeAndGetHandover();

        validate(manager, handover, null, "{\"receivedAmountXof\":400}")
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(handover))
                .andExpect(jsonPath("$.shiftId").value(shiftA.toString()))
                .andExpect(jsonPath("$.driverId").value(driverA.toString()))
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.cashRideCount").value(1))
                .andExpect(jsonPath("$.expectedAmountXof").value(400))
                .andExpect(jsonPath("$.declaredAmountXof").value(400))
                .andExpect(jsonPath("$.receivedAmountXof").value(400))
                .andExpect(jsonPath("$.discrepancyXof").value(0))
                .andExpect(jsonPath("$.comment").value(nullValue()))
                .andExpect(jsonPath("$.validatedBy.userId").value(manager.toString()))
                .andExpect(jsonPath("$.validatedBy.role").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.validatedAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern(UTC_INSTANT)));

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM fidju.cash_handovers WHERE id = ?::uuid", handover);
        assertThat(row.get("status")).isEqualTo("VALIDATED");
        assertThat(row.get("received_amount_xof")).isEqualTo(400L);
        assertThat(row.get("discrepancy_xof")).isEqualTo(0L);
        assertThat(row.get("validated_by_user_id")).isEqualTo(manager);
        assertThat(row.get("validated_by_role")).isEqualTo("FLEET_MANAGER");

        Map<String, Object> journal = journalOf(handover);
        assertThat(journal.get("shift_id")).isEqualTo(shiftA);
        assertThat(journal.get("driver_id")).isEqualTo(driverA);
        assertThat(journal.get("validated_by_user_id")).isEqualTo(manager);
        assertThat(journal.get("validated_by_role")).isEqualTo("FLEET_MANAGER");
        assertThat(journal.get("cash_ride_count")).isEqualTo(1);
        assertThat(journal.get("expected_amount_xof")).isEqualTo(400L);
        assertThat(journal.get("declared_amount_xof")).isEqualTo(400L);
        assertThat(journal.get("received_amount_xof")).isEqualTo(400L);
        assertThat(journal.get("discrepancy_xof")).isEqualTo(0L);
        assertThat(journal.get("comment")).isNull();
        // Heure de la validation : la même dans la remise et dans le journal, en UTC.
        assertThat(jdbc.queryForObject(
                        "SELECT h.validated_at = v.validated_at FROM fidju.cash_handovers h"
                                + " JOIN fidju.cash_handover_validations v ON v.cash_handover_id = h.id WHERE h.id = ?::uuid",
                        Boolean.class,
                        handover))
                .isTrue();

        // Journal applicatif : identifiants et présence d'un écart, jamais un montant.
        List<String> lines = output.getAll().lines()
                .filter(line -> line.contains("Remise de caisse " + handover) && line.contains("validée par"))
                .toList();
        assertThat(lines).hasSize(1);
        String line = lines.get(0).substring(lines.get(0).indexOf("Remise de caisse "));
        assertThat(line).contains(manager.toString()).contains("écart : non.");
        assertThat(line.replace(handover, "").replace(shiftA.toString(), "").replace(driverA.toString(), "")
                        .replace(manager.toString(), ""))
                .doesNotContain("400")
                .doesNotContain("XOF");
    }

    /**
     * Écart non nul avec un commentaire : accepté ; écart négatif (manque) comme positif (excédent). Le commentaire est
     * gardé dans la remise et dans le journal, jamais dans le journal applicatif.
     */
    @ParameterizedTest
    @ValueSource(longs = {450, 0, 650})
    void aDiscrepancyWithACommentIsAcceptedAndJournaled(long received, CapturedOutput output) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, 0);
        pay(ride, 500, null).andExpect(status().isCreated());
        String handover = closeAndGetHandover();

        validate(manager, handover, null, body(received, COMMENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.expectedAmountXof").value(500))
                .andExpect(jsonPath("$.receivedAmountXof").value(received))
                .andExpect(jsonPath("$.discrepancyXof").value(received - 500))
                .andExpect(jsonPath("$.comment").value(COMMENT));

        Map<String, Object> journal = journalOf(handover);
        assertThat(journal.get("expected_amount_xof")).isEqualTo(500L);
        assertThat(journal.get("received_amount_xof")).isEqualTo(received);
        assertThat(journal.get("discrepancy_xof")).isEqualTo(received - 500);
        assertThat(journal.get("comment")).isEqualTo(COMMENT);
        assertThat(output.getAll()).doesNotContain(COMMENT).contains("écart : oui.");
    }

    /** Écart non nul sans commentaire (absent, vide ou fait d'espaces) : 422, rien n'est écrit. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"receivedAmountXof\":450}", "{\"receivedAmountXof\":450,\"comment\":null}",
        "{\"receivedAmountXof\":450,\"comment\":\"\"}", "{\"receivedAmountXof\":550,\"comment\":\"   \"}"})
    void aDiscrepancyWithoutCommentIsRefused(String body) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, 0);
        pay(ride, 500, null).andExpect(status().isCreated());
        String handover = closeAndGetHandover();

        expectProblem(validate(manager, handover, null, body), 422, "DISCREPANCY_COMMENT_REQUIRED");

        assertPending(handover);
    }

    /** Remise déjà validée : {@code 409 CASH_HANDOVER_ALREADY_VALIDATED}, sans clé comme avec une autre clé. */
    @Test
    void aValidatedHandoverIsNotValidatedAgain() throws Exception {
        String handover = closeAndGetHandover();
        validate(manager, handover, null, "{\"receivedAmountXof\":0}").andExpect(status().isOk());
        String first = jdbc.queryForObject(
                "SELECT validated_at::text FROM fidju.cash_handovers WHERE id = ?::uuid", String.class, handover);

        expectProblem(validate(manager, handover, null, "{\"receivedAmountXof\":0}"), 409,
                "CASH_HANDOVER_ALREADY_VALIDATED");
        expectProblem(validate(UUID.randomUUID(), handover, UUID.randomUUID(), body(100, COMMENT)), 409,
                "CASH_HANDOVER_ALREADY_VALIDATED");

        assertThat(journalCount(handover)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT validated_at::text FROM fidju.cash_handovers WHERE id = ?::uuid", String.class, handover))
                .isEqualTo(first);
        assertThat(jdbc.queryForObject(
                        "SELECT received_amount_xof FROM fidju.cash_handovers WHERE id = ?::uuid", Long.class, handover))
                .isZero();
    }

    @Test
    void anUnknownOrMalformedHandoverIsNotFound() throws Exception {
        expectProblem(validate(manager, UUID.randomUUID().toString(), null, "{\"receivedAmountXof\":0}"), 404,
                "RESOURCE_NOT_FOUND");
        expectProblem(validate(manager, "pas-un-uuid", null, "{\"receivedAmountXof\":0}"), 404, "RESOURCE_NOT_FOUND");
    }

    static Stream<Arguments> invalidBodies() {
        return Stream.of(
                Arguments.of("{}", "receivedAmountXof"),
                Arguments.of("{\"receivedAmountXof\":null}", "receivedAmountXof"),
                Arguments.of("{\"receivedAmountXof\":-1}", "receivedAmountXof"),
                Arguments.of("{\"receivedAmountXof\":500.0}", "receivedAmountXof"),
                Arguments.of("{\"receivedAmountXof\":500.5}", "receivedAmountXof"),
                Arguments.of("{\"receivedAmountXof\":\"500\"}", "receivedAmountXof"),
                Arguments.of("{\"receivedAmountXof\":true}", "receivedAmountXof"),
                Arguments.of("{\"receivedAmountXof\":9223372036854775808}", "receivedAmountXof"),
                Arguments.of("{\"receivedAmountXof\":500,\"comment\":\"" + "x".repeat(1001) + "\"}", "comment"),
                Arguments.of("{\"receivedAmountXof\":500,\"comment\":\"a\\u0000b\"}", "comment"));
    }

    /** Corps invalide : {@code 400 VALIDATION_ERROR} sur son champ, rien n'est écrit ni mémorisé. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBodies")
    void anInvalidBodyIsRefusedOnItsField(String body, String field) throws Exception {
        String handover = closeAndGetHandover();

        expectProblem(validate(manager, handover, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));

        assertPending(handover);
        assertThat(storedResponses("validateCashHandover")).isZero();
    }

    @Test
    void anAbsentOrUnreadableBodyIsRefused() throws Exception {
        String handover = closeAndGetHandover();
        expectProblem(asManager(manager, post(HANDOVERS + "/" + handover + "/validate")), 400, "VALIDATION_ERROR");
        expectProblem(asManager(manager, post(HANDOVERS + "/" + handover + "/validate")
                        .contentType(MediaType.APPLICATION_JSON).content("{pas du json")),
                400,
                "VALIDATION_ERROR");
        expectProblem(validate(manager, handover, null, "null"), 400, "VALIDATION_ERROR");
        assertPending(handover);
    }

    // ---------------------------------------------------------------- idempotence (IdempotencyKeyOptional)

    /**
     * Même clé, même corps : même réponse avec {@code Idempotent-Replayed}, une seule validation et une seule ligne du
     * journal. Même clé, autre corps : {@code 422 IDEMPOTENCY_KEY_REUSED}. Un refus est mémorisé et rejoué.
     */
    @Test
    void replayingTheSameValidationReturnsTheSameResponse() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, 0);
        pay(ride, 500, null).andExpect(status().isCreated());
        String handover = closeAndGetHandover();
        UUID key = UUID.randomUUID();

        // Refus mémorisé avec sa clé, puis rejoué tel quel.
        UUID refusedKey = UUID.randomUUID();
        String refused = expectProblem(validate(manager, handover, refusedKey, body(450, null)), 422,
                        "DISCREPANCY_COMMENT_REQUIRED")
                .andReturn().getResponse().getContentAsString();
        String refusedAgain = validate(manager, handover, refusedKey, body(450, null))
                .andExpect(status().is(422))
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(refusedAgain).isEqualTo(refused);
        assertPending(handover);

        String first = validate(manager, handover, key, body(450, COMMENT))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(ShiftIdempotency.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();
        String replayed = validate(manager, handover, key, body(450, COMMENT))
                .andExpect(status().isOk())
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(replayed).isEqualTo(first);
        assertThat(journalCount(handover)).isEqualTo(1);

        expectProblem(validate(manager, handover, key, body(500, null)), 422, "IDEMPOTENCY_KEY_REUSED");
        // La clé est propre à l'appelant : un autre gestionnaire avec la même clé est traité, et refusé (déjà validée).
        expectProblem(validate(UUID.randomUUID(), handover, key, body(450, COMMENT)), 409,
                "CASH_HANDOVER_ALREADY_VALIDATED");
        assertThat(journalCount(handover)).isEqualTo(1);
    }

    @Test
    void anIdempotencyKeyThatIsNotAUuidIsRefused() throws Exception {
        String handover = closeAndGetHandover();
        expectProblem(asManager(manager, post(HANDOVERS + "/" + handover + "/validate").header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"receivedAmountXof\":0}")),
                400,
                "VALIDATION_ERROR");
        assertPending(handover);
    }

    // ---------------------------------------------------------------- rôles (x-roles [FLEET_MANAGER])

    @Test
    void theRouteRequiresAToken() throws Exception {
        mvc.perform(post(HANDOVERS + "/" + UUID.randomUUID() + "/validate")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"receivedAmountXof\":0}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    /**
     * Seul {@code FLEET_MANAGER} valide ; {@code ADMIN}, {@code DRIVER} (depuis une tablette identifiée) et les autres
     * rôles reçoivent {@code 403}, au filtre, même avec un corps illisible et une clé invalide : rien n'est lu ni écrit.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("allRoles")
    void onlyTheFleetManagerValidates(String role) throws Exception {
        String handover = closeAndGetHandover();
        UUID caller = UUID.randomUUID();

        var refusedOrNot = mvc.perform(post(HANDOVERS + "/" + handover + "/validate")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(caller.toString()).bearer())
                        .header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON).content("{pas du json"))
                .andReturn().getResponse();
        if (role.equals("FLEET_MANAGER")) {
            assertThat(refusedOrNot.getStatus()).isEqualTo(400);
        } else {
            assertThat(refusedOrNot.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(refusedOrNot.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }

        var response = mvc.perform(post(HANDOVERS + "/" + handover + "/validate")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).subject(caller.toString()).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"receivedAmountXof\":0}"))
                .andReturn().getResponse();
        if (role.equals("FLEET_MANAGER")) {
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(journalCount(handover)).isEqualTo(1);
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertPending(handover);
        }
    }

    /** Le chauffeur, depuis la tablette de son véhicule, ne valide pas sa propre remise. */
    @Test
    void theDriverDoesNotValidateHisOwnHandover() throws Exception {
        String handover = closeAndGetHandover();
        expectProblem(
                asDriver(driverA, T1, post(HANDOVERS + "/" + handover + "/validate")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"receivedAmountXof\":0}")),
                403,
                "FORBIDDEN");
        assertPending(handover);
    }

    // ---------------------------------------------------------------- encaissement après la fermeture

    /**
     * Encaissement en espèces arrivé après la fermeture du service (renvoi de la file de la tablette), remise à valider :
     * la remise est recalculée (nombre de courses, montant attendu, montant déclaré), et la validation porte sur le montant
     * recalculé. Après la validation, un encaissement tardif est refusé ({@code 409 CASH_HANDOVER_ALREADY_VALIDATED}) : rien
     * n'est écrit, la course reste {@code TERMINEE} (courses non payées), la remise ne bouge plus.
     */
    @Test
    void aLateCashPaymentRecalculatesThePendingHandoverAndIsRefusedOnceItIsValidated(CapturedOutput output)
            throws Exception {
        UUID first = insertRide(driverA, V1, shiftA, 0);
        UUID second = insertRide(driverA, V1, shiftA, 100);
        UUID third = insertRide(driverA, V1, shiftA, 0);
        pay(first, 500, null).andExpect(status().isCreated());
        String handover = closeAndGetHandover();
        assertAmounts(handover, 1, 500, 500);

        // Encaissement rejoué après la fermeture : 400 dus, 380 déclarés avec un motif.
        pay(second, 380, REASON).andExpect(status().isCreated());
        assertAmounts(handover, 2, 900, 880);
        asManager(manager, get(HANDOVERS + "/" + handover))
                .andExpect(jsonPath("$.status").value("PENDING_VALIDATION"))
                .andExpect(jsonPath("$.cashRideCount").value(2))
                .andExpect(jsonPath("$.expectedAmountXof").value(900))
                .andExpect(jsonPath("$.declaredAmountXof").value(880));
        assertThat(output.getAll()).contains("Remise de caisse " + handover + " du service " + shiftA
                + " recalculée après un encaissement en espèces : 2 course(s)");

        // Validation sur le montant recalculé.
        validate(manager, handover, null, body(880, COMMENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expectedAmountXof").value(900))
                .andExpect(jsonPath("$.discrepancyXof").value(-20));
        assertThat(journalOf(handover).get("expected_amount_xof")).isEqualTo(900L);

        // Encaissement tardif après la validation : refusé, mémorisé avec sa clé et rejoué tel quel.
        UUID lateKey = UUID.randomUUID();
        String refused = expectProblem(pay(third, 500, null, lateKey), 409, "CASH_HANDOVER_ALREADY_VALIDATED")
                .andReturn().getResponse().getContentAsString();
        String replayed = pay(third, 500, null, lateKey)
                .andExpect(status().is(409))
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(replayed).isEqualTo(refused);
        assertThat(rideStatus(third)).isEqualTo("TERMINEE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.payments WHERE ride_id = ?", Integer.class, third))
                .isZero();
        assertAmounts(handover, 2, 900, 880);
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM fidju.cash_handovers WHERE id = ?::uuid", String.class, handover))
                .isEqualTo("VALIDATED");
    }

    /** Un encaissement pendant le service ne touche à aucune remise : elle sera créée à la fermeture. */
    @Test
    void aCashPaymentDuringTheShiftIsCountedAtTheClosing() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, 0);
        pay(ride, 500, null).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.cash_handovers WHERE shift_id = ?", Integer.class, shiftA))
                .isZero();
        String handover = closeAndGetHandover();
        assertAmounts(handover, 1, 500, 500);
    }

    /**
     * L'encaissement prend le verrou du service (exigence de la conformité sur #208) : un encaissement qui arrive pendant
     * une fermeture encore en cours l'attend, puis recalcule la remise créée par elle, qui le compte.
     */
    @Test
    void aCashPaymentWaitsForAClosingInProgressAndRecalculatesItsHandover() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, 0);
        UUID handover = UUID.randomUUID();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection closing = dataSource.getConnection()) {
            closing.setAutoCommit(false);
            // Fermeture en cours, sous le verrou du service : service fermé et remise créée à zéro, pas encore validés.
            try (PreparedStatement lock = closing.prepareStatement(
                    "SELECT id FROM fidju.shifts WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, shiftA);
                lock.executeQuery().close();
            }
            try (PreparedStatement close = closing.prepareStatement(
                    "UPDATE fidju.shifts SET status = 'CLOSED', closed_by_role = 'DRIVER', ended_at = now(), end_odometer_km = 1010 WHERE id = ?")) {
                close.setObject(1, shiftA);
                close.executeUpdate();
            }
            try (PreparedStatement create = closing.prepareStatement(
                    "INSERT INTO fidju.cash_handovers (id, shift_id, driver_id, status, cash_ride_count,"
                            + " expected_amount_xof, declared_amount_xof, created_at)"
                            + " VALUES (?, ?, ?, 'PENDING_VALIDATION', 0, 0, 0, now())")) {
                create.setObject(1, handover);
                create.setObject(2, shiftA);
                create.setObject(3, driverA);
                create.executeUpdate();
            }

            Future<MvcResult> payment = pool.submit(() -> pay(ride, 500, null).andReturn());
            awaitALockWait();
            assertThat(payment).isNotDone();
            closing.commit();

            assertThat(payment.get(30, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(201);
        } finally {
            pool.shutdownNow();
        }
        assertAmounts(handover.toString(), 1, 500, 500);
        assertThat(rideStatus(ride)).isEqualTo("PAYEE");
    }

    /**
     * Un encaissement qui arrive pendant une validation encore en cours l'attend (verrou de la remise), puis voit la
     * remise validée et est refusé : rien n'est écrit, la course reste non payée.
     */
    @Test
    void aCashPaymentWaitsForAValidationInProgressAndIsThenRefused() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, 0);
        String handover = closeAndGetHandover();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection validating = dataSource.getConnection()) {
            validating.setAutoCommit(false);
            try (PreparedStatement lock = validating.prepareStatement(
                    "SELECT id FROM fidju.cash_handovers WHERE id = ?::uuid FOR UPDATE")) {
                lock.setString(1, handover);
                lock.executeQuery().close();
            }
            try (PreparedStatement validate = validating.prepareStatement(
                    "UPDATE fidju.cash_handovers SET status = 'VALIDATED', received_amount_xof = 0,"
                            + " discrepancy_xof = 0, validated_by_user_id = ?, validated_by_role = 'FLEET_MANAGER',"
                            + " validated_at = now() WHERE id = ?::uuid")) {
                validate.setObject(1, manager);
                validate.setString(2, handover);
                validate.executeUpdate();
            }

            Future<MvcResult> payment = pool.submit(() -> pay(ride, 500, null).andReturn());
            awaitALockWait();
            assertThat(payment).isNotDone();
            validating.commit();

            var response = payment.get(30, TimeUnit.SECONDS).getResponse();
            assertThat(response.getStatus()).isEqualTo(409);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code"))
                    .isEqualTo("CASH_HANDOVER_ALREADY_VALIDATED");
        } finally {
            pool.shutdownNow();
        }
        assertThat(rideStatus(ride)).isEqualTo("TERMINEE");
        assertAmounts(handover, 0, 0, 0);
    }

    // ---------------------------------------------------------------- outils

    private void awaitALockWait() {
        await().atMost(WAIT).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'",
                Integer.class) > 0);
    }

    private ResultActions validate(UUID caller, String handover, UUID key, String body) throws Exception {
        MockHttpServletRequestBuilder request = post(HANDOVERS + "/" + handover + "/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (key != null) {
            request.header(KEY, key.toString());
        }
        return asManager(caller, request);
    }

    private static String body(long received, String comment) {
        return "{\"receivedAmountXof\":" + received + (comment == null ? "" : ",\"comment\":\"" + comment + "\"") + "}";
    }

    private ResultActions asManager(UUID manager, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION,
                TestTokens.tokenFor("FLEET_MANAGER").subject(manager.toString()).bearer()));
    }

    private ResultActions asDriver(UUID driver, UUID tablet, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION, TestTokens.driverOn(tablet).subject(driver.toString()).bearer()));
    }

    /** Fermeture du service du chauffeur A depuis la tablette de V1, à 1010 km ; identifiant de la remise créée. */
    private String closeAndGetHandover() throws Exception {
        String summary = asDriver(driverA, T1, post(SHIFTS + "/" + shiftA + "/close")
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"endOdometerKm\":1010}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(summary, "$.cashHandoverId");
    }

    private ResultActions pay(UUID ride, long amount, String reason) throws Exception {
        return pay(ride, amount, reason, UUID.randomUUID());
    }

    /** Encaissement en espèces par le chauffeur A depuis la tablette de V1 (route réelle du module Paiement). */
    private ResultActions pay(UUID ride, long amount, String reason, UUID key) throws Exception {
        String body = "{\"rideId\":\"" + ride + "\",\"amountXof\":" + amount
                + (reason == null ? "" : ",\"discrepancyReason\":\"" + reason + "\"") + "}";
        return asDriver(driverA, T1, post(CASH).header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private void assertPending(String handover) {
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM fidju.cash_handovers WHERE id = ?::uuid", String.class, handover))
                .isEqualTo("PENDING_VALIDATION");
        assertThat(jdbc.queryForObject(
                        "SELECT received_amount_xof FROM fidju.cash_handovers WHERE id = ?::uuid", Long.class, handover))
                .isNull();
        assertThat(journalCount(handover)).isZero();
    }

    private void assertAmounts(String handover, int count, long expected, long declared) {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT cash_ride_count, expected_amount_xof, declared_amount_xof FROM fidju.cash_handovers"
                        + " WHERE id = ?::uuid",
                handover);
        assertThat(row.get("cash_ride_count")).isEqualTo(count);
        assertThat(row.get("expected_amount_xof")).isEqualTo(expected);
        assertThat(row.get("declared_amount_xof")).isEqualTo(declared);
    }

    private Map<String, Object> journalOf(String handover) {
        return jdbc.queryForMap(
                "SELECT * FROM fidju.cash_handover_validations WHERE cash_handover_id = ?::uuid", handover);
    }

    private int journalCount(String handover) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.cash_handover_validations WHERE cash_handover_id = ?::uuid",
                Integer.class,
                handover);
    }

    private int storedResponses(String operation) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM fidju.driver_idempotent_requests WHERE operation = ?", Integer.class, operation);
    }

    private String rideStatus(UUID ride) {
        return jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride);
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate);
    }

    private UUID insertOpenShift(UUID driver, UUID vehicle) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', now() - interval '8 hours', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    /**
     * Course hélée {@code TERMINEE} écrite directement, version et révision à 1 ; prix annoncé 500 XOF, réduction donnée,
     * montant dû en conséquence.
     */
    private UUID insertRide(UUID driver, UUID vehicle, UUID shift, long discount) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, ?, 'TERMINEE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, ?, ?, 'CASH', ?, ?, ?, ?,"
                        + " now(), now())",
                id,
                discount == 0 ? "HELEE" : "OPERATEUR",
                driver,
                vehicle,
                shift,
                fare,
                discount,
                500 - discount,
                discount == 0 ? null : "+221700000008",
                discount == 0 ? null : "Client Fictif Validation",
                discount == 0 ? null : "fr",
                discount == 0 ? null : UUID.randomUUID());
        return id;
    }
}
