package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/** Routes d'administration des codes promotionnels (L1-PRC-02, partie 1) de bout en bout, vraie base PostgreSQL. */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class PromoCodeApiIntegrationTests {

    private static final String CODES = "/api/v1/admin/promo-codes";
    private static final String ADMIN_SUB = "0190d0a0-0000-7000-8000-000000000a11";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyTheTables() {
        deleteAll();
        // Tarif initial (500 XOF), quel que soit l'ordre des tests.
        PricingSchemaIntegrationTests.resetToInitialFare();
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterAll
    static void cleanUp() {
        deleteAll();
    }

    private static void deleteAll() {
        TestDatabase.owner().execute("DELETE FROM fidju.promo_code_changes");
        TestDatabase.owner().execute("DELETE FROM fidju.promo_codes");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "TABLET"})
    void onlyTheAdministratorIsAdmitted(String role) throws Exception {
        String one = CODES + "/" + UUID.randomUUID();
        for (MockHttpServletRequestBuilder request : List.of(
                get(CODES), json(post(CODES), body("ROLE-1")), get(one), json(patch(one), "{\"active\":false}"),
                json(post(CODES), "{"))) {
            mvc.perform(request.header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        assertThat(count("promo_codes")).isZero();
    }

    @Test
    void aTokenIsRequired() throws Exception {
        mvc.perform(get(CODES)).andExpect(status().isUnauthorized());
        mvc.perform(json(post(CODES), body("ANONYME"))).andExpect(status().isUnauthorized());
    }

    @Test
    void creationIsReturnedAndJournalled() throws Exception {
        String id = JsonPath.read(
                admin(json(post(CODES), body("bienvenue")))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.code").value("BIENVENUE"))
                        .andExpect(jsonPath("$.discountType").value("FIXED_AMOUNT"))
                        .andExpect(jsonPath("$.discountAmountXof").value(100))
                        .andExpect(jsonPath("$.discountPercent").value(nullValue()))
                        .andExpect(jsonPath("$.validFrom").value("2027-01-01T00:00:00Z"))
                        .andExpect(jsonPath("$.usageCount").value(0))
                        .andExpect(jsonPath("$.active").value(true))
                        .andExpect(jsonPath("$.createdBy.userId").value(ADMIN_SUB))
                        .andExpect(jsonPath("$.createdBy.role").value("ADMIN"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.id");

        admin(get(CODES + "/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.code").value("BIENVENUE"));
        Map<String, Object> line = jdbc.queryForMap(
                "SELECT changed_by_user_id::text AS author, changed_at, before_state::text AS before,"
                        + " after_state ->> 'code' AS code FROM fidju.promo_code_changes");
        assertThat(line.get("author")).isEqualTo(ADMIN_SUB);
        assertThat(line.get("changed_at")).isNotNull();
        assertThat(line.get("before")).isNull();
        assertThat(line.get("code")).isEqualTo("BIENVENUE");
    }

    @Test
    void theSameCodeInAnotherCaseIsAConflict() throws Exception {
        create("Noel-27");

        admin(json(post(CODES), body("NOEL-27")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROMO_CODE_ALREADY_EXISTS"));

        assertThat(count("promo_codes")).isEqualTo(1);
        assertThat(count("promo_code_changes")).isEqualTo(1);
    }

    @Test
    void invalidRequestsWriteNothing() throws Exception {
        admin(json(post(CODES), body("CODE-X").replace("100", "0")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("discountAmountXof"));
        admin(json(post(CODES), "{")).andExpect(status().isBadRequest());
        admin(get(CODES + "/pas-un-uuid")).andExpect(status().isBadRequest());
        admin(get(CODES).param("limit", "0")).andExpect(status().isBadRequest());
        admin(get(CODES).param("cursor", "n'importe quoi")).andExpect(status().isBadRequest());
        admin(get(CODES + "/" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        admin(json(patch(CODES + "/" + UUID.randomUUID()), "{\"active\":false}")).andExpect(status().isNotFound());
        assertThat(count("promo_codes")).isZero();
    }

    @Test
    void modificationIsJournalledWithBeforeAndAfterAndNoOpIsNot() throws Exception {
        String id = create("ETE-2027");

        admin(json(patch(CODES + "/" + id), "{\"discountAmountXof\":150,\"active\":false,\"maxTotalUses\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.discountAmountXof").value(150))
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.maxTotalUses").value(10));
        admin(json(patch(CODES + "/" + id), "{\"active\":false}")).andExpect(status().isOk());

        assertThat(count("promo_code_changes")).isEqualTo(2);
        Map<String, Object> line = jdbc.queryForMap(
                "SELECT changed_by_user_id::text AS author,"
                        + " before_state ->> 'discountAmountXof' AS old_amount, before_state ->> 'active' AS old_active,"
                        + " after_state ->> 'discountAmountXof' AS new_amount, after_state ->> 'active' AS new_active"
                        + " FROM fidju.promo_code_changes WHERE before_state IS NOT NULL");
        assertThat(line)
                .containsEntry("author", ADMIN_SUB)
                .containsEntry("old_amount", "100")
                .containsEntry("old_active", "true")
                .containsEntry("new_amount", "150")
                .containsEntry("new_active", "false");
    }

    @Test
    void theDiscountOfAUsedCodeIsFrozenButTheRestIsNot() throws Exception {
        String id = create("FIGE-27");
        // Aucun code de cette partie n'enregistre d'usage : la date du premier usage est posée en SQL.
        TestDatabase.owner().update("UPDATE fidju.promo_codes SET first_used_at = now() WHERE id = ?::uuid", id);

        admin(json(patch(CODES + "/" + id), "{\"discountAmountXof\":200}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROMO_CODE_NOT_EDITABLE"));
        admin(json(patch(CODES + "/" + id), "{\"discountAmountXof\":100,\"active\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        assertThat(count("promo_code_changes")).isEqualTo(2);
    }

    @Test
    void codeLengthAndPercentageBoundsApply() throws Exception {
        admin(json(post(CODES), body("ABCDE")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("code"));
        create("ABCDEF");
        admin(json(post(CODES), percentBody("CENT-PC", 100)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("discountPercent"));
        String id = JsonPath.read(
                admin(json(post(CODES), percentBody("QUASI-PC", 99)))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.id");
        admin(json(patch(CODES + "/" + id), "{\"discountPercent\":100}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("discountPercent"));
        admin(json(patch(CODES + "/" + id), "{\"discountPercent\":50}")).andExpect(status().isOk());
        admin(json(patch(CODES + "/" + id), "{\"discountPercent\":99}")).andExpect(status().isOk());
    }

    @Test
    void aFixedAmountStaysBelowTheCurrentFare() throws Exception {
        admin(json(post(CODES), body("GRATUIT").replace("100", "500")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("discountAmountXof"));
        assertThat(count("promo_codes")).isZero();
        String id = JsonPath.read(
                admin(json(post(CODES), body("PRESQUE").replace("100", "499")))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.id");
        admin(json(patch(CODES + "/" + id), "{\"discountAmountXof\":500}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("discountAmountXof"));
        admin(json(patch(CODES + "/" + id), "{\"discountAmountXof\":498}")).andExpect(status().isOk());
        admin(json(patch(CODES + "/" + id), "{\"discountAmountXof\":499}")).andExpect(status().isOk());
        assertThat(count("promo_code_changes")).isEqualTo(3);
    }

    @Test
    void theListIsNewestFirstFilteredAndPaged() throws Exception {
        create("CODE-UN");
        String second = create("CODE-DEUX");
        create("CODE-TROIS");
        admin(json(patch(CODES + "/" + second), "{\"active\":false}")).andExpect(status().isOk());

        String first = admin(get(CODES).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].code").value("CODE-TROIS"))
                .andExpect(jsonPath("$.items[1].code").value("CODE-DEUX"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        admin(get(CODES).param("limit", "2").param("cursor", JsonPath.<String>read(first, "$.nextCursor")))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].code").value("CODE-UN"))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        admin(get(CODES).param("active", "false"))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].code").value("CODE-DEUX"));
        admin(get(CODES).param("code", "code-trois"))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].code").value("CODE-TROIS"));
        admin(get(CODES).param("code", "CODE-TRO")).andExpect(jsonPath("$.items", hasSize(0)));
    }

    @Test
    void anIdempotencyKeyReplaysTheResponse() throws Exception {
        String key = UUID.randomUUID().toString();

        admin(json(post(CODES), body("CLE-27")).header("Idempotency-Key", key)).andExpect(status().isCreated());
        admin(json(post(CODES), body("CLE-27")).header("Idempotency-Key", key))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.code").value("CLE-27"));
        admin(json(post(CODES), body("AUTRE-27")).header("Idempotency-Key", key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        // Le refus métier est mémorisé sans annuler la transaction.
        String other = UUID.randomUUID().toString();
        for (int i = 0; i < 2; i++) {
            admin(json(post(CODES), body("CLE-27")).header("Idempotency-Key", other)).andExpect(status().isConflict());
        }

        assertThat(count("promo_codes")).isEqualTo(1);
        assertThat(count("promo_code_changes")).isEqualTo(1);
    }

    @Test
    void anIdempotencyKeyThatIsNotAUuidIsRefused() throws Exception {
        admin(json(post(CODES), body("CLE-27")).header("Idempotency-Key", "pas-un-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));

        assertThat(count("promo_codes")).isZero();
    }

    @Test
    void theApplicationRoleCannotRewriteTheCodeOrItsAuthorship() throws Exception {
        create("GARDE-27");

        for (String assignment : List.of("code = 'AUTRE'", "discount_type = 'PERCENTAGE'", "created_at = now()")) {
            assertThatThrownBy(() -> jdbc.update("UPDATE fidju.promo_codes SET " + assignment))
                    .hasStackTraceContaining("permission denied");
        }
    }

    @Test
    void theApplicationRoleCannotRewriteTheJournalOrDeleteACode() throws Exception {
        create("TRACE-27");

        assertThatThrownBy(() -> jdbc.update("UPDATE fidju.promo_code_changes SET changed_at = now()"))
                .hasStackTraceContaining("permission denied");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.promo_code_changes"))
                .hasStackTraceContaining("permission denied");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM fidju.promo_codes"))
                .hasStackTraceContaining("permission denied");
    }

    private String create(String code) throws Exception {
        String response = admin(json(post(CODES), body(code)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(response, "$.id");
    }

    private static String body(String code) {
        return "{\"code\":\"" + code + "\",\"discountType\":\"FIXED_AMOUNT\",\"discountAmountXof\":100,"
                + "\"validFrom\":\"2027-01-01T00:00:00Z\"}";
    }

    private static String percentBody(String code, int percent) {
        return "{\"code\":\"" + code + "\",\"discountType\":\"PERCENTAGE\",\"discountPercent\":" + percent
                + ",\"validFrom\":\"2027-01-01T00:00:00Z\"}";
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private ResultActions admin(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION,
                TestTokens.token("fidju-backoffice", "ADMIN").subject(ADMIN_SUB).bearer()));
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju." + table, Integer.class);
    }
}
