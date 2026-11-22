package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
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
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Jetons push ({@code registerPushDevice} et {@code unregisterPushDevice}, L1-NOT-01, partie 1) de bout en bout dans le
 * cœur : jetons signés localement et contrôles réels de la sécurité, contrôleur, idempotence, service et vraie base
 * PostgreSQL (Testcontainers) : rôles du contrat, création, renouvellement, réattribution, retrait (installation absente
 * ou d'un autre compte), clé d'idempotence obligatoire et rejouée, validation du corps, et absence du jeton dans les
 * réponses, les réponses mémorisées et les journaux.
 *
 * <p><strong>Données de test fictives</strong> : jetons inventés, reconnaissables, identifiants aléatoires.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class PushDeviceApiIntegrationTests {

    private static final String DEVICES = "/api/v1/notifications/devices/";
    private static final String KEY = "Idempotency-Key";

    private static final String TOKEN = "jeton-fcm-fictif-AAA111";
    private static final String OTHER_TOKEN = "jeton-fcm-fictif-BBB222";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    private UUID installation;
    private UUID passenger;

    @BeforeEach
    void anInstallationAndAPassenger() {
        clean();
        TestTablets.ensureRoleTablet(jdbc);
        installation = UUID.randomUUID();
        passenger = UUID.randomUUID();
    }

    @AfterEach
    void leaveNothing() {
        clean();
    }

    private void clean() {
        jdbc.update("DELETE FROM fidju.push_devices");
        jdbc.update("DELETE FROM fidju.notification_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @Test
    void theRoutesRequireAToken() throws Exception {
        mvc.perform(put(DEVICES + installation)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("ANDROID", "PASSENGER", TOKEN, null)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(delete(DEVICES + installation).header(KEY, UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertThat(deviceCount()).isZero();
    }

    /** registerPushDevice : PASSENGER, DRIVER ; le back-office et la tablette sont refusés (403). */
    @ParameterizedTest(name = "registerPushDevice en {0}")
    @MethodSource("allRoles")
    void registerPushDeviceAcceptsExactlyTheRolesOfTheContract(String role) throws Exception {
        String app = role.equals("DRIVER") ? "DRIVER" : "PASSENGER";

        MvcResult result = register(UUID.randomUUID(), role, installation, UUID.randomUUID(),
                        body("ANDROID", app, TOKEN, null))
                .andReturn();

        switch (role) {
            case "PASSENGER", "DRIVER" -> assertThat(result.getResponse().getStatus()).as(role).isEqualTo(200);
            default -> {
                assertThat(result.getResponse().getStatus()).as(role).isEqualTo(403);
                assertThat(mapper.readTree(result.getResponse().getContentAsString()).get("code").asText())
                        .isEqualTo("FORBIDDEN");
                assertThat(deviceCount()).isZero();
            }
        }
    }

    /** unregisterPushDevice : PASSENGER, DRIVER ; le back-office et la tablette sont refusés (403). */
    @ParameterizedTest(name = "unregisterPushDevice en {0}")
    @MethodSource("allRoles")
    void unregisterPushDeviceAcceptsExactlyTheRolesOfTheContract(String role) throws Exception {
        MvcResult result = unregister(UUID.randomUUID(), role, installation, UUID.randomUUID()).andReturn();

        assertThat(result.getResponse().getStatus())
                .as(role)
                .isEqualTo(role.equals("PASSENGER") || role.equals("DRIVER") ? 204 : 403);
    }

    @ParameterizedTest(name = "refus de {0} avant toute lecture de la clé ou du corps")
    @MethodSource("allRoles")
    void aRefusedRoleIsRefusedBeforeTheHeaderAndTheBodyAreRead(String role) throws Exception {
        if (role.equals("PASSENGER") || role.equals("DRIVER")) {
            return;
        }
        // Ni clé d'idempotence, ni corps valide : le filtre répond 403, pas 400.
        mvc.perform(put(DEVICES + installation)
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), role))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isForbidden());
        mvc.perform(delete(DEVICES + installation).header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), role)))
                .andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- enregistrement

    @Test
    void aNewInstallationIsRegisteredForTheCaller() throws Exception {
        String response = register(passenger, "PASSENGER", installation, UUID.randomUUID(),
                        body("ANDROID", "PASSENGER", TOKEN, "2.4.1"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.installationId").value(installation.toString()))
                .andExpect(jsonPath("$.platform").value("ANDROID"))
                .andExpect(jsonPath("$.app").value("PASSENGER"))
                .andExpect(jsonPath("$.appVersion").value("2.4.1"))
                .andExpect(jsonPath("$.updatedAt").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();

        // Le jeton ne revient jamais : le corps ne porte que les cinq champs du schéma PushDevice.
        JsonNode json = mapper.readTree(response);
        assertThat(fieldNames(json)).containsExactlyInAnyOrder(
                "installationId", "platform", "app", "appVersion", "updatedAt");
        assertThat(response).doesNotContain(TOKEN).doesNotContainIgnoringCase("pushToken");

        Map<String, Object> row = device();
        assertThat(row.get("user_id")).isEqualTo(passenger);
        assertThat(row.get("platform")).isEqualTo("ANDROID");
        assertThat(row.get("app")).isEqualTo("PASSENGER");
        assertThat(row.get("push_token")).isEqualTo(TOKEN);
        assertThat(row.get("app_version")).isEqualTo("2.4.1");
        assertThat(OffsetDateTime.parse(json.get("updatedAt").asText()).toInstant())
                .isEqualTo(((java.sql.Timestamp) row.get("updated_at")).toInstant());
    }

    @Test
    void theAppVersionIsOptional() throws Exception {
        register(passenger, "PASSENGER", installation, UUID.randomUUID(), body("IOS", "PASSENGER", TOKEN, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.platform").value("IOS"))
                .andExpect(jsonPath("$.appVersion").value(org.hamcrest.Matchers.nullValue()));
        assertThat(device().get("app_version")).isNull();
    }

    @Test
    void theDriverAppRegistersItsInstallation() throws Exception {
        UUID driver = UUID.randomUUID();

        register(driver, "DRIVER", installation, UUID.randomUUID(), body("ANDROID", "DRIVER", TOKEN, "1.0.0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.app").value("DRIVER"));
        assertThat(device().get("user_id")).isEqualTo(driver);
    }

    @Test
    void renewingTheTokenKeepsOneRowAndReplacesTheToken() throws Exception {
        register(passenger, "PASSENGER", installation, UUID.randomUUID(), body("ANDROID", "PASSENGER", TOKEN, "1"))
                .andExpect(status().isOk());
        Object createdAt = device().get("created_at");

        register(passenger, "PASSENGER", installation, UUID.randomUUID(),
                        body("ANDROID", "PASSENGER", OTHER_TOKEN, "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appVersion").value("2"));

        assertThat(deviceCount()).isEqualTo(1);
        Map<String, Object> row = device();
        assertThat(row.get("push_token")).isEqualTo(OTHER_TOKEN);
        assertThat(row.get("app_version")).isEqualTo("2");
        assertThat(row.get("user_id")).isEqualTo(passenger);
        // Même compte : la date de rattachement est conservée.
        assertThat(row.get("created_at")).isEqualTo(createdAt);
    }

    @Test
    void anInstallationOfAnotherUserWithTheSameTokenIsReassignedToTheCaller() throws Exception {
        UUID driver = UUID.randomUUID();
        register(driver, "DRIVER", installation, UUID.randomUUID(), body("ANDROID", "DRIVER", TOKEN, "1"))
                .andExpect(status().isOk());

        // Même appareil (même jeton), autre compte : réattribuée.
        register(passenger, "PASSENGER", installation, UUID.randomUUID(), body("ANDROID", "PASSENGER", TOKEN, "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.app").value("PASSENGER"));

        // L'ancien rattachement a disparu : une seule ligne, au nom du nouvel utilisateur.
        assertThat(deviceCount()).isEqualTo(1);
        assertThat(device().get("user_id")).isEqualTo(passenger);
        assertThat(device().get("push_token")).isEqualTo(TOKEN);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.push_devices WHERE user_id = ?", Integer.class, driver))
                .isZero();
        // L'ancien utilisateur ne peut plus retirer l'installation, qui n'est plus la sienne.
        unregister(driver, "DRIVER", installation, UUID.randomUUID()).andExpect(status().isNoContent());
        assertThat(deviceCount()).isEqualTo(1);
    }

    @Test
    void anInstallationOfAnotherUserWithAnotherTokenIsRefusedAndUnchanged(CapturedOutput output) throws Exception {
        UUID driver = UUID.randomUUID();
        register(driver, "DRIVER", installation, UUID.randomUUID(), body("ANDROID", "DRIVER", TOKEN, "1"))
                .andExpect(status().isOk());
        Object updatedAt = device().get("updated_at");

        String response = expectProblem(
                        register(passenger, "PASSENGER", installation, UUID.randomUUID(),
                                body("IOS", "PASSENGER", OTHER_TOKEN, "2")),
                        409,
                        "PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT")
                .andReturn().getResponse().getContentAsString();

        // Ligne inchangée, propriétaire initial intact ; ni jeton ni compte dans la réponse ni dans les journaux.
        assertThat(deviceCount()).isEqualTo(1);
        Map<String, Object> row = device();
        assertThat(row.get("user_id")).isEqualTo(driver);
        assertThat(row.get("push_token")).isEqualTo(TOKEN);
        assertThat(row.get("platform")).isEqualTo("ANDROID");
        assertThat(row.get("app")).isEqualTo("DRIVER");
        assertThat(row.get("app_version")).isEqualTo("1");
        assertThat(row.get("updated_at")).isEqualTo(updatedAt);
        assertThat(response).doesNotContain(TOKEN, OTHER_TOKEN, driver.toString());
        assertThat(output.getAll()).doesNotContain(TOKEN, OTHER_TOKEN);
        // Le propriétaire peut toujours renouveler son jeton.
        register(driver, "DRIVER", installation, UUID.randomUUID(), body("ANDROID", "DRIVER", OTHER_TOKEN, "1"))
                .andExpect(status().isOk());
        assertThat(device().get("push_token")).isEqualTo(OTHER_TOKEN);
    }

    @Test
    void theRefusalIsMemorisedWithTheKeyAndReplayed() throws Exception {
        UUID driver = UUID.randomUUID();
        register(driver, "DRIVER", installation, UUID.randomUUID(), body("ANDROID", "DRIVER", TOKEN, null))
                .andExpect(status().isOk());
        UUID key = UUID.randomUUID();
        String payload = body("ANDROID", "PASSENGER", OTHER_TOKEN, null);

        expectProblem(register(passenger, "PASSENGER", installation, key, payload), 409,
                "PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT");
        expectProblem(register(passenger, "PASSENGER", installation, key, payload), 409,
                "PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT")
                .andExpect(header().string("Idempotent-Replayed", "true"));

        assertThat(device().get("user_id")).isEqualTo(driver);
        assertThat(jdbc.queryForList(
                        "SELECT response_body FROM fidju.notification_idempotent_requests", String.class))
                .allSatisfy(stored -> assertThat(stored).doesNotContain(TOKEN, OTHER_TOKEN));
    }

    @Test
    void severalInstallationsOfTheSameUserCoexist() throws Exception {
        UUID other = UUID.randomUUID();
        register(passenger, "PASSENGER", installation, UUID.randomUUID(), body("ANDROID", "PASSENGER", TOKEN, null))
                .andExpect(status().isOk());
        register(passenger, "PASSENGER", other, UUID.randomUUID(), body("IOS", "PASSENGER", OTHER_TOKEN, null))
                .andExpect(status().isOk());

        assertThat(deviceCount()).isEqualTo(2);
    }

    // ---------------------------------------------------------------- retrait

    @Test
    void unregisteringRemovesTheInstallationOfTheCaller() throws Exception {
        register(passenger, "PASSENGER", installation, UUID.randomUUID(), body("ANDROID", "PASSENGER", TOKEN, null))
                .andExpect(status().isOk());

        unregister(passenger, "PASSENGER", installation, UUID.randomUUID())
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(deviceCount()).isZero();
    }

    @Test
    void unregisteringAnAbsentInstallationIsStillNoContent() throws Exception {
        unregister(passenger, "PASSENGER", installation, UUID.randomUUID()).andExpect(status().isNoContent());
        // Une seconde fois, avec une autre clé : même réponse.
        unregister(passenger, "PASSENGER", installation, UUID.randomUUID()).andExpect(status().isNoContent());
    }

    @Test
    void unregisteringTheInstallationOfAnotherUserChangesNothingAndRevealsNothing() throws Exception {
        UUID driver = UUID.randomUUID();
        register(driver, "DRIVER", installation, UUID.randomUUID(), body("ANDROID", "DRIVER", TOKEN, null))
                .andExpect(status().isOk());

        // Même réponse que pour une installation absente.
        unregister(passenger, "PASSENGER", installation, UUID.randomUUID())
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(deviceCount()).isEqualTo(1);
        assertThat(device().get("user_id")).isEqualTo(driver);
        assertThat(device().get("push_token")).isEqualTo(TOKEN);
    }

    // ---------------------------------------------------------------- Idempotency-Key

    @Test
    void theIdempotencyKeyIsRequired() throws Exception {
        expectProblem(
                mvc.perform(put(DEVICES + installation)
                        .header(HttpHeaders.AUTHORIZATION, bearer(passenger, "PASSENGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("ANDROID", "PASSENGER", TOKEN, null))),
                400,
                "IDEMPOTENCY_KEY_MISSING");
        expectProblem(
                mvc.perform(delete(DEVICES + installation)
                        .header(HttpHeaders.AUTHORIZATION, bearer(passenger, "PASSENGER"))),
                400,
                "IDEMPOTENCY_KEY_MISSING");
        assertThat(deviceCount()).isZero();
        assertThat(storedResponses()).isZero();
    }

    @Test
    void anIdempotencyKeyThatIsNotAUuidIsInvalid() throws Exception {
        expectProblem(
                mvc.perform(put(DEVICES + installation)
                        .header(HttpHeaders.AUTHORIZATION, bearer(passenger, "PASSENGER"))
                        .header(KEY, "pas-un-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("ANDROID", "PASSENGER", TOKEN, null))),
                400,
                "VALIDATION_ERROR");
        assertThat(deviceCount()).isZero();
    }

    @Test
    void replayingTheSameRegistrationReturnsTheSameResponseWithoutReprocessing() throws Exception {
        UUID key = UUID.randomUUID();
        String payload = body("ANDROID", "PASSENGER", TOKEN, "1");

        String first = register(passenger, "PASSENGER", installation, key, payload)
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andReturn().getResponse().getContentAsString();
        Object updatedAt = device().get("updated_at");

        String second = register(passenger, "PASSENGER", installation, key, payload)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(mapper.readTree(second)).isEqualTo(mapper.readTree(first));
        // Pas de second traitement : la ligne n'a pas été réécrite.
        assertThat(device().get("updated_at")).isEqualTo(updatedAt);
        assertThat(deviceCount()).isEqualTo(1);
        assertThat(storedResponses()).isEqualTo(1);
    }

    @Test
    void replayingAnUnregistrationReturnsNoContentWithTheReplayHeader() throws Exception {
        UUID key = UUID.randomUUID();
        register(passenger, "PASSENGER", installation, UUID.randomUUID(), body("ANDROID", "PASSENGER", TOKEN, null))
                .andExpect(status().isOk());

        unregister(passenger, "PASSENGER", installation, key).andExpect(status().isNoContent());
        // L'app se réenregistre, puis le retrait rejoué (même clé) ne retire pas la nouvelle ligne.
        register(passenger, "PASSENGER", installation, UUID.randomUUID(), body("ANDROID", "PASSENGER", TOKEN, null))
                .andExpect(status().isOk());
        unregister(passenger, "PASSENGER", installation, key)
                .andExpect(status().isNoContent())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(content().string(""));

        assertThat(deviceCount()).isEqualTo(1);
    }

    @Test
    void theSameKeyWithAnotherBodyOrAnotherOperationIsRefused() throws Exception {
        UUID key = UUID.randomUUID();
        register(passenger, "PASSENGER", installation, key, body("ANDROID", "PASSENGER", TOKEN, null))
                .andExpect(status().isOk());

        expectProblem(
                register(passenger, "PASSENGER", installation, key, body("ANDROID", "PASSENGER", OTHER_TOKEN, null)),
                422,
                "IDEMPOTENCY_KEY_REUSED");
        expectProblem(unregister(passenger, "PASSENGER", installation, key), 422, "IDEMPOTENCY_KEY_REUSED");

        assertThat(device().get("push_token")).isEqualTo(TOKEN);
    }

    @Test
    void theSameKeyFromAnotherCallerIsAnotherRequest() throws Exception {
        UUID key = UUID.randomUUID();
        register(passenger, "PASSENGER", installation, key, body("ANDROID", "PASSENGER", TOKEN, null))
                .andExpect(status().isOk());

        register(UUID.randomUUID(), "PASSENGER", UUID.randomUUID(), key, body("IOS", "PASSENGER", OTHER_TOKEN, null))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));

        assertThat(deviceCount()).isEqualTo(2);
    }

    @Test
    void theMemorisedResponseNeverContainsTheToken() throws Exception {
        register(passenger, "PASSENGER", installation, UUID.randomUUID(), body("ANDROID", "PASSENGER", TOKEN, null))
                .andExpect(status().isOk());

        List<String> bodies = jdbc.queryForList(
                "SELECT response_body FROM fidju.notification_idempotent_requests", String.class);
        assertThat(bodies).hasSize(1);
        assertThat(bodies.get(0)).doesNotContain(TOKEN);
    }

    // ---------------------------------------------------------------- validation

    @Test
    void anInvalidBodyIsRefusedBeforeAnythingIsStored() throws Exception {
        String longToken = "x".repeat(4097);
        List<String[]> cases = List.of(
                new String[] {"{}", "VALIDATION_ERROR"},
                new String[] {body("WINDOWS", "PASSENGER", TOKEN, null), "VALIDATION_ERROR"},
                new String[] {body("android", "PASSENGER", TOKEN, null), "VALIDATION_ERROR"},
                new String[] {body("ANDROID", "OPERATOR", TOKEN, null), "VALIDATION_ERROR"},
                new String[] {body("ANDROID", "PASSENGER", "", null), "VALIDATION_ERROR"},
                new String[] {body("ANDROID", "PASSENGER", longToken, null), "VALIDATION_ERROR"},
                new String[] {body("ANDROID", "PASSENGER", TOKEN, "v".repeat(31)), "VALIDATION_ERROR"},
                // L'app doit être celle du rôle de l'appelant (un passager ne déclare pas l'app chauffeur).
                new String[] {body("ANDROID", "DRIVER", TOKEN, null), "VALIDATION_ERROR"},
                new String[] {"{\"platform\":\"ANDROID\",\"app\":\"PASSENGER\",\"pushToken\":{\"a\":1}}",
                    "VALIDATION_ERROR"},
                new String[] {"pas du json " + TOKEN, "VALIDATION_ERROR"});

        for (String[] c : cases) {
            expectProblem(register(passenger, "PASSENGER", installation, UUID.randomUUID(), c[0]), 400, c[1]);
        }

        assertThat(deviceCount()).isZero();
        assertThat(storedResponses()).isZero();
    }

    @Test
    void theValidationErrorNamesTheFieldWithoutTheValue() throws Exception {
        register(passenger, "PASSENGER", installation, UUID.randomUUID(), body("WINDOWS", "PASSENGER", TOKEN, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("platform"));
        register(passenger, "PASSENGER", installation, UUID.randomUUID(), body("ANDROID", "PASSENGER", "x".repeat(4097), null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("pushToken"));
    }

    @Test
    void theLimitsOfTheContractAreAccepted() throws Exception {
        register(passenger, "PASSENGER", installation, UUID.randomUUID(),
                        body("ANDROID", "PASSENGER", "t".repeat(4096), "v".repeat(30)))
                .andExpect(status().isOk());
        register(passenger, "PASSENGER", UUID.randomUUID(), UUID.randomUUID(), body("ANDROID", "PASSENGER", "t", null))
                .andExpect(status().isOk());
    }

    @Test
    void anInstallationIdThatIsNotAUuidIsInvalid() throws Exception {
        expectProblem(
                mvc.perform(put(DEVICES + "pas-un-uuid")
                        .header(HttpHeaders.AUTHORIZATION, bearer(passenger, "PASSENGER"))
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("ANDROID", "PASSENGER", TOKEN, null))),
                400,
                "VALIDATION_ERROR");
        expectProblem(
                mvc.perform(delete(DEVICES + "pas-un-uuid")
                        .header(HttpHeaders.AUTHORIZATION, bearer(passenger, "PASSENGER"))
                        .header(KEY, UUID.randomUUID().toString())),
                400,
                "VALIDATION_ERROR");
    }

    // ---------------------------------------------------------------- données personnelles

    @Test
    void theTokenAppearsInNoLogAndNoErrorResponse(CapturedOutput output) throws Exception {
        List<String> responses = new ArrayList<>();
        responses.add(register(passenger, "PASSENGER", installation, UUID.randomUUID(),
                        body("ANDROID", "PASSENGER", TOKEN, null))
                .andReturn().getResponse().getContentAsString());
        UUID key = UUID.randomUUID();
        responses.add(register(passenger, "PASSENGER", installation, key, body("ANDROID", "PASSENGER", OTHER_TOKEN, null))
                .andReturn().getResponse().getContentAsString());
        // Rejeu, clé réutilisée, corps invalide, corps illisible, app qui n'est pas celle du rôle, mauvais rôle.
        responses.add(register(passenger, "PASSENGER", installation, key, body("ANDROID", "PASSENGER", OTHER_TOKEN, null))
                .andReturn().getResponse().getContentAsString());
        responses.add(register(passenger, "PASSENGER", installation, key, body("IOS", "PASSENGER", OTHER_TOKEN, null))
                .andReturn().getResponse().getContentAsString());
        responses.add(register(passenger, "PASSENGER", installation, UUID.randomUUID(),
                        body("WINDOWS", "PASSENGER", OTHER_TOKEN, null))
                .andReturn().getResponse().getContentAsString());
        responses.add(register(passenger, "PASSENGER", installation, UUID.randomUUID(), "{\"pushToken\":\"" + OTHER_TOKEN)
                .andReturn().getResponse().getContentAsString());
        responses.add(register(passenger, "PASSENGER", installation, UUID.randomUUID(),
                        body("ANDROID", "DRIVER", OTHER_TOKEN, null))
                .andReturn().getResponse().getContentAsString());
        responses.add(register(UUID.randomUUID(), "OPERATOR", installation, UUID.randomUUID(),
                        body("ANDROID", "PASSENGER", OTHER_TOKEN, null))
                .andReturn().getResponse().getContentAsString());
        responses.add(unregister(passenger, "PASSENGER", installation, UUID.randomUUID())
                .andReturn().getResponse().getContentAsString());

        assertThat(output.getAll()).doesNotContain(TOKEN, OTHER_TOKEN);
        assertThat(String.join("\n", responses)).doesNotContain(TOKEN, OTHER_TOKEN);
    }

    // ---------------------------------------------------------------- outils

    private static String body(String platform, String app, String token, String version) {
        StringBuilder json = new StringBuilder("{\"platform\":\"" + platform + "\",\"app\":\"" + app + "\"");
        json.append(",\"pushToken\":\"").append(token).append('"');
        if (version != null) {
            json.append(",\"appVersion\":\"").append(version).append('"');
        }
        return json.append('}').toString();
    }

    private ResultActions register(UUID subject, String role, UUID installationId, UUID key, String body)
            throws Exception {
        return mvc.perform(put(DEVICES + installationId)
                .header(HttpHeaders.AUTHORIZATION, bearer(subject, role))
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions unregister(UUID subject, String role, UUID installationId, UUID key) throws Exception {
        return mvc.perform(delete(DEVICES + installationId)
                .header(HttpHeaders.AUTHORIZATION, bearer(subject, role))
                .header(KEY, key.toString()));
    }

    private static String bearer(UUID subject, String role) {
        return TestTokens.tokenFor(role).subject(subject.toString()).bearer();
    }

    private static Set<String> fieldNames(JsonNode json) {
        Set<String> names = new java.util.TreeSet<>();
        json.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private Map<String, Object> device() {
        return jdbc.queryForMap("SELECT * FROM fidju.push_devices WHERE installation_id = ?", installation);
    }

    private int deviceCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.push_devices", Integer.class);
    }

    private int storedResponses() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.notification_idempotent_requests", Integer.class);
    }
}
