package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static sn.fidju.account.OtpServiceIntegrationTests.wrong;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.PassengerLoginException.Reason;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * {@code verifyOtp} de bout en bout (L1-ACC-01, issue #671, partie 2) : sécurité réelle (limite par adresse IP, route
 * ouverte), contrôleur, service du code, comptes, vraie base PostgreSQL (Testcontainers), horloge réglable, faux
 * fournisseur SMS qui garde les codes, faux Keycloak d'administration à échecs programmés et faux émetteur de jetons
 * ({@link TestPassengerTokenIssuer}). La route est ouverte par un émetteur de jetons de test et par les deux réglages de
 * la limite.
 *
 * <p><strong>Valeurs d'essai propres aux tests, pas des valeurs décidées</strong> (la limite par adresse de
 * {@code verifyOtp} est une question ouverte au product owner) : 8 vérifications par adresse et par heure ; pour
 * {@code requestOtp} (afin de prouver l'indépendance des deux limites) : 3 demandes par adresse et par heure. Chaque test
 * utilise sa propre adresse (adresses de documentation, RFC 5737) et ses propres numéros fictifs.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.verify-otp.per-ip-limit=8",
            "fidju.anonymous-access.verify-otp.per-ip-window=1h",
            "fidju.anonymous-access.request-otp.per-ip-limit=3",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.min-response-time=150ms",
            "logging.level.sn.fidju=DEBUG"
        })
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    OtpTestConfiguration.class,
    VerifyOtpApiIntegrationTests.Doubles.class
})
@ExtendWith(OutputCaptureExtension.class)
class VerifyOtpApiIntegrationTests {

    private static final String VERIFICATIONS = "/api/v1/auth/otp/verifications";
    private static final String REQUESTS = "/api/v1/auth/otp/requests";

    private static final String PHONE = "+221770001401";
    private static final String OTHER_PHONE = "+221770001402";

    private static final AtomicInteger NEXT_ADDRESS = new AtomicInteger(10);

    /** Faux Keycloak d'administration à échecs programmés, prioritaire sur celui du cœur, et émetteur de jetons de test. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Doubles {

        @Bean
        @Primary
        ScriptedKeycloakAdmin verifyOtpKeycloakAdmin(MutableClock clock) {
            return new ScriptedKeycloakAdmin(clock);
        }

        @Bean
        TestPassengerTokenIssuer verifyOtpTokenIssuer(DataSource dataSource) {
            return new TestPassengerTokenIssuer(dataSource);
        }
    }

    private record Pending(UUID id, String code) {}

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private CapturingOtpSender sms;

    @Autowired
    private OtpService otp;

    @Autowired
    private ScriptedKeycloakAdmin keycloak;

    @Autowired
    private TestPassengerTokenIssuer issuer;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM fidju.passenger_keycloak_usernames");
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.users WHERE phone_number LIKE '+2217700014%'");
        clock.set(OtpTestConfiguration.START);
        sms.clear();
        keycloak.reset();
        issuer.reset();
    }

    // ---------------------------------------------------------------- 200

    @Test
    void aCorrectCodeCreatesThePassengerAndGivesTheTokens(CapturedOutput output) throws Exception {
        Pending pending = pending(PHONE);
        int storedBefore = count("account_idempotent_requests");

        MockHttpServletResponse response = verify(pending, PHONE, pending.code(), freshAddress())
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("no-store")))
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(300))
                .andExpect(jsonPath("$.refreshExpiresIn").value(2_592_000))
                .andExpect(jsonPath("$.newAccount").value(true))
                .andReturn()
                .getResponse();

        String body = response.getContentAsString();
        UUID userId = UUID.fromString(JsonPath.read(body, "$.userId"));
        assertThat(JsonPath.<String>read(body, "$.accessToken")).isEqualTo("acces-" + userId);
        assertThat(JsonPath.<String>read(body, "$.refreshToken")).isEqualTo("renouvellement-" + userId);
        assertThat(issuer.issuedFor()).containsExactly(userId);
        assertThat(jdbc.queryForObject(
                        "SELECT id FROM fidju.users WHERE phone_number = ?", UUID.class, PHONE))
                .isEqualTo(userId);
        assertThat(consumed(pending.id())).isTrue();
        assertThat(failedAttempts(PHONE)).isZero();
        // Rien n'est mémorisé : la route n'écrit aucune réponse d'idempotence.
        assertThat(count("account_idempotent_requests")).isEqualTo(storedBefore);

        // Journaux : ni le code, ni un jeton, ni le numéro complet.
        assertThat(output.getAll())
                .doesNotContain("code=" + pending.code())
                .doesNotContain("\"" + pending.code() + "\"")
                .doesNotContain("acces-", "renouvellement-")
                .doesNotContain(PHONE);
    }

    @Test
    void noTransactionAndNoDatabaseConnectionIsHeldWhileTheTokensAreIssued() throws Exception {
        Pending first = pending(PHONE);
        verify(first, PHONE, first.code(), freshAddress()).andExpect(status().isOk());
        // Seconde connexion du même passager, puis première connexion d'un autre : l'émission se fait dans les deux cas
        // hors de toute transaction (celle du code est validée avant, celle du compte aussi).
        Pending second = pending(PHONE);
        verify(second, PHONE, second.code(), freshAddress()).andExpect(status().isOk());
        Pending other = pending(OTHER_PHONE);
        verify(other, OTHER_PHONE, other.code(), freshAddress()).andExpect(status().isOk());

        assertThat(issuer.issuedFor()).hasSize(3);
        assertThat(issuer.transactionActive()).containsOnly(false);
        assertThat(issuer.activeConnectionsDuringIssue()).containsOnly(0);
    }

    @Test
    void aKnownPassengerKeepsTheSameAccountOnTheNextLogin() throws Exception {
        Pending first = pending(PHONE);
        String firstBody = verify(first, PHONE, first.code(), freshAddress())
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        Pending second = pending(PHONE);

        verify(second, PHONE, second.code(), freshAddress())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newAccount").value(false))
                .andExpect(jsonPath("$.userId").value(JsonPath.<String>read(firstBody, "$.userId")));
        assertThat(count("users WHERE phone_number = '" + PHONE + "'")).isEqualTo(1);
    }

    @Test
    void anIdempotencyKeyIsIgnoredAndNothingIsRemembered() throws Exception {
        Pending pending = pending(PHONE);
        String key = UUID.randomUUID().toString();

        verify(pending, PHONE, pending.code(), freshAddress(), key)
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
        // La même clé et le même corps : pas de rejeu mémorisé, le code est consommé (reçu comme toute vérification).
        verify(pending, PHONE, pending.code(), freshAddress(), key)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"));

        assertThat(count("account_idempotent_requests")).isZero();
        assertThat(issuer.issuedFor()).hasSize(1);
    }

    // ---------------------------------------------------------------- rejeu et concurrence

    @Test
    void aReplayAfterASuccessIsOtpExpiredWithoutANewAccountNorTokens() throws Exception {
        Pending pending = pending(PHONE);
        verify(pending, PHONE, pending.code(), freshAddress()).andExpect(status().isOk());
        long usersBefore = count("users WHERE phone_number = '" + PHONE + "'");

        // Réponse perdue en réseau dégradé : l'app renvoie la même vérification.
        verify(pending, PHONE, pending.code(), freshAddress())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());

        assertThat(issuer.issuedFor()).hasSize(1);
        assertThat(count("users WHERE phone_number = '" + PHONE + "'")).isEqualTo(usersBefore);
        assertThat(failedAttempts(PHONE)).as("un rejeu ne compte aucun essai erroné").isZero();
    }

    @Test
    void twoSimultaneousVerificationsOfTheSameCodeGiveOneSuccessAndOneOtpExpired() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 3; round++) {
                String phone = "+22177000144" + round;
                Pending pending = pending(phone);
                CountDownLatch go = new CountDownLatch(1);
                List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    String address = freshAddress();
                    calls.add(executor.submit(() -> {
                        go.await();
                        return verify(pending, phone, pending.code(), address).andReturn().getResponse();
                    }));
                }
                go.countDown();

                List<Integer> statuses = new ArrayList<>();
                String failureBody = null;
                for (Future<MockHttpServletResponse> call : calls) {
                    MockHttpServletResponse response = call.get(60, TimeUnit.SECONDS);
                    statuses.add(response.getStatus());
                    if (response.getStatus() != 200) {
                        failureBody = response.getContentAsString();
                    }
                }

                assertThat(statuses).as("tour %d", round).containsExactlyInAnyOrder(200, 422);
                assertThat(JsonPath.<String>read(failureBody, "$.code")).isEqualTo("OTP_EXPIRED");
                assertThat(count("users WHERE phone_number = '" + phone + "'")).as("un seul compte").isEqualTo(1);
                assertThat(failedAttempts(phone)).isZero();
            }
            assertThat(issuer.issuedFor()).as("une seule émission par tour").hasSize(3);
        } finally {
            executor.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- refus du code

    @Test
    void aWrongCodeIs422OtpInvalidAndIsCountedThenTheRightCodeStillWorks() throws Exception {
        Pending pending = pending(PHONE);

        verify(pending, PHONE, wrong(pending.code()), freshAddress())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("OTP_INVALID"))
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));

        assertThat(failedAttempts(PHONE)).isEqualTo(1);
        assertThat(consumed(pending.id())).isFalse();
        verify(pending, PHONE, pending.code(), freshAddress()).andExpect(status().isOk());
        assertThat(failedAttempts(PHONE)).as("un succès remet le compteur à zéro").isZero();
    }

    @Test
    void tooManyWrongCodesLockTheNumberEvenForTheRightCode() throws Exception {
        Pending pending = pending(PHONE);
        String address = freshAddress();

        for (int attempt = 1; attempt < 5; attempt++) {
            verify(pending, PHONE, wrong(pending.code()), address)
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("OTP_INVALID"));
        }
        MockHttpServletResponse locked = verify(pending, PHONE, wrong(pending.code()), address)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("OTP_LOCKED"))
                .andReturn()
                .getResponse();
        assertThat(Long.parseLong(locked.getHeader(HttpHeaders.RETRY_AFTER))).isBetween(1L, 900L);

        // Pendant le blocage, même le bon code est refusé, et n'est pas consommé.
        verify(pending, PHONE, pending.code(), address)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.code").value("OTP_LOCKED"));
        assertThat(consumed(pending.id())).isFalse();
        assertThat(issuer.issuedFor()).isEmpty();
    }

    @Test
    void anUnknownExpiredOrForeignRequestIsOtpExpiredAndCountsNothing() throws Exception {
        Pending pending = pending(PHONE);
        Pending foreign = pending(OTHER_PHONE);

        // Identifiant inconnu.
        verify(new Pending(UUID.randomUUID(), pending.code()), PHONE, pending.code(), freshAddress())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"));
        // Demande d'un autre numéro, avec le bon code de celle-ci.
        verify(foreign, PHONE, foreign.code(), freshAddress())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"));
        // Demande expirée.
        clock.advance(Duration.ofMinutes(6));
        verify(pending, PHONE, pending.code(), freshAddress())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"));

        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(failedAttempts(OTHER_PHONE)).isZero();
        assertThat(consumed(pending.id())).isFalse();
        assertThat(consumed(foreign.id())).isFalse();
        assertThat(issuer.issuedFor()).isEmpty();
    }

    // ---------------------------------------------------------------- refus après un code correct

    @Test
    void anAccountOfAnotherRoleIs403ForbiddenWithoutTokenAndTheCodeIsConsumed() throws Exception {
        Pending pending = pending(PHONE);
        insertUser(PHONE, "{DRIVER}", true);

        verify(pending, PHONE, pending.code(), freshAddress())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());

        assertThat(consumed(pending.id())).isTrue();
        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(issuer.issuedFor()).isEmpty();
    }

    @Test
    void aDisabledPassengerIs403AccountDisabled() throws Exception {
        Pending first = pending(PHONE);
        verify(first, PHONE, first.code(), freshAddress()).andExpect(status().isOk());
        jdbc.update("UPDATE fidju.users SET enabled = false WHERE phone_number = ?", PHONE);
        Pending second = pending(PHONE);
        issuer.reset();

        verify(second, PHONE, second.code(), freshAddress())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));

        assertThat(consumed(second.id())).isTrue();
        assertThat(issuer.issuedFor()).isEmpty();
    }

    /** L1-ACC-03 : après la demande de suppression, le même numéro ne se reconnecte pas pendant le délai. */
    @Test
    void afterADeletionRequestTheSameNumberIs403AccountDisabled() throws Exception {
        Pending first = pending(PHONE);
        String body = verify(first, PHONE, first.code(), freshAddress())
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String userId = JsonPath.read(body, "$.userId");
        mvc.perform(post("/api/v1/me/deletion-request")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("PASSENGER").subject(userId).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isAccepted());
        Pending second = pending(PHONE);
        issuer.reset();

        verify(second, PHONE, second.code(), freshAddress())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));

        assertThat(issuer.issuedFor()).isEmpty();
        // La désactivation Keycloak, asynchrone, est terminée avant le nettoyage.
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE completion_date IS NULL"
                                + " AND serialized_event LIKE ?",
                        Integer.class, "%" + userId + "%"))
                .isZero());
        jdbc.update("DELETE FROM fidju.account_deletion_events");
        jdbc.update("DELETE FROM fidju.account_deletion_requests");
    }

    @Test
    void aRefusalOfKeycloakForTheAccountIsTheSame403() throws Exception {
        Pending notPassenger = pending(PHONE);
        issuer.failWith(new PassengerLoginException(Reason.NOT_A_PASSENGER_ACCOUNT));
        verify(notPassenger, PHONE, notPassenger.code(), freshAddress())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        Pending disabled = pending(OTHER_PHONE);
        issuer.failWith(new PassengerLoginException(Reason.ACCOUNT_DISABLED));
        verify(disabled, OTHER_PHONE, disabled.code(), freshAddress())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
    }

    // ---------------------------------------------------------------- 502

    @Test
    void aKeycloakFailureAfterACorrectCodeIs502WithAFixedTextAndCountsNoAttempt(CapturedOutput output)
            throws Exception {
        Pending pending = pending(PHONE);
        String leak = "CORPS-KEYCLOAK-" + UUID.randomUUID();
        issuer.failWith(new KeycloakAdminException("Keycloak a répondu " + leak, new IllegalStateException(leak)));

        MockHttpServletResponse response = verify(pending, PHONE, pending.code(), freshAddress())
                .andExpect(status().isBadGateway())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("IDENTITY_PROVIDER_ERROR"))
                .andExpect(jsonPath("$.detail").value(VerifyOtpController.IDENTITY_PROVIDER_DETAIL))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andReturn()
                .getResponse();

        assertThat(response.getContentAsString()).doesNotContain(leak, PHONE, pending.code());
        // Le code est consommé, aucun essai erroné n'est compté, le compte déjà créé est gardé.
        assertThat(consumed(pending.id())).isTrue();
        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(count("users WHERE phone_number = '" + PHONE + "'")).isEqualTo(1);
        // Rejouer la même vérification ne rend rien de plus : OTP_EXPIRED, sans nouvel essai auprès de Keycloak.
        int issued = issuer.issuedFor().size();
        verify(pending, PHONE, pending.code(), freshAddress())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"));
        assertThat(issuer.issuedFor()).hasSize(issued);
        assertThat(output.getAll()).doesNotContain(leak).doesNotContain(PHONE);

        // Avec un nouveau code, la connexion suivante retrouve le compte déjà créé.
        issuer.failWith(null);
        Pending next = pending(PHONE);
        verify(next, PHONE, next.code(), freshAddress())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newAccount").value(false));
    }

    @Test
    void anAccountCreationFailureInKeycloakIs502AndLeavesNoLocalAccount() throws Exception {
        Pending pending = pending(PHONE);
        keycloak.failRoleAssignment(true);

        verify(pending, PHONE, pending.code(), freshAddress())
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("IDENTITY_PROVIDER_ERROR"))
                .andExpect(jsonPath("$.detail").value(VerifyOtpController.IDENTITY_PROVIDER_DETAIL));

        assertThat(consumed(pending.id())).isTrue();
        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(count("users WHERE phone_number = '" + PHONE + "'")).isZero();
        assertThat(issuer.issuedFor()).isEmpty();

        keycloak.failRoleAssignment(false);
        Pending next = pending(PHONE);
        verify(next, PHONE, next.code(), freshAddress())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newAccount").value(true));
    }

    // ---------------------------------------------------------------- 400

    @Test
    void anInvalidBodyIs400WithoutReadingTheDatabaseNorCountingAnAttempt() throws Exception {
        Pending pending = pending(PHONE);
        String id = pending.id().toString();
        List<String> bodies = List.of(
                "{}",
                "{\"otpRequestId\":\"x\",\"phoneNumber\":\"" + PHONE + "\",\"code\":\"123456\"}",
                "{\"otpRequestId\":\"" + id + "\",\"phoneNumber\":\"0770001401\",\"code\":\"123456\"}",
                "{\"otpRequestId\":\"" + id + "\",\"phoneNumber\":\"" + PHONE + "\",\"code\":\"12\"}",
                "{\"otpRequestId\":\"" + id + "\",\"phoneNumber\":\"" + PHONE + "\"}",
                "pas du json");
        for (String body : bodies) {
            mvc.perform(post(VERIFICATIONS)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body)
                            .with(from(freshAddress())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }

        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(consumed(pending.id())).isFalse();
    }

    // ---------------------------------------------------------------- jeton présenté

    @Test
    void anInvalidTokenIsRefusedAsOnEveryOtherRoute() throws Exception {
        Pending pending = pending(PHONE);

        mvc.perform(withBody(pending, PHONE, pending.code(), freshAddress(), null)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer pas-un-jeton"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        assertThat(consumed(pending.id())).isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"TABLET", "PASSENGER", "DRIVER", "ADMIN"})
    void aValidTokenOfAnyRoleIsForbiddenAndTheCodeIsNotConsumed(String role) throws Exception {
        TestTablets.ensureRoleTablet(jdbc);
        Pending pending = pending(PHONE);

        mvc.perform(withBody(pending, PHONE, pending.code(), freshAddress(), null)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(consumed(pending.id())).isFalse();
        assertThat(issuer.issuedFor()).isEmpty();
    }

    @Test
    void onlyThePostOfVerifyOtpIsOpenWithoutToken() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(VERIFICATIONS))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(VERIFICATIONS + "/autre")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- limite par adresse IP

    @Test
    void theAddressLimitRefusesWith429AndRetryAfterBeforeAnyDatabaseReadOrBodyRead() throws Exception {
        Pending pending = pending(PHONE);
        String address = freshAddress();
        for (int call = 0; call < 8; call++) {
            // Identifiant inconnu : OTP_EXPIRED, sans compter d'essai ; seul le compteur de l'adresse avance.
            verify(new Pending(UUID.randomUUID(), "123456"), PHONE, "123456", address)
                    .andExpect(status().isUnprocessableEntity());
        }

        // Neuvième appel : 429, même avec le bon code, et avec un corps invalide (le corps n'est pas lu).
        MockHttpServletResponse refused = verify(pending, PHONE, pending.code(), address)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andReturn()
                .getResponse();
        assertThat(Long.parseLong(refused.getHeader(HttpHeaders.RETRY_AFTER))).isBetween(1L, 3600L);
        mvc.perform(post(VERIFICATIONS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("pas du json")
                        .with(from(address)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        // Le code n'a pas été consommé, aucun essai n'a été compté, aucune émission.
        assertThat(consumed(pending.id())).isFalse();
        assertThat(failedAttempts(PHONE)).isZero();
        assertThat(issuer.issuedFor()).isEmpty();
        // Une autre adresse n'est pas limitée : le même code réussit.
        verify(pending, PHONE, pending.code(), freshAddress()).andExpect(status().isOk());
    }

    @Test
    void theAddressLimitOfVerifyOtpAndTheOneOfRequestOtpAreIndependent() throws Exception {
        // 1. requestOtp épuisée pour l'adresse (3 demandes admises, la quatrième limitée) : verifyOtp reste servie.
        String requestSide = freshAddress();
        for (int i = 0; i < 3; i++) {
            requestOtp("+22177000145" + i, requestSide).andExpect(status().isAccepted());
        }
        requestOtp("+221770001459", requestSide).andExpect(status().isTooManyRequests());
        for (int i = 0; i < 8; i++) {
            verify(new Pending(UUID.randomUUID(), "123456"), PHONE, "123456", requestSide)
                    .andExpect(status().isUnprocessableEntity());
        }
        verify(new Pending(UUID.randomUUID(), "123456"), PHONE, "123456", requestSide)
                .andExpect(status().isTooManyRequests());

        // 2. verifyOtp épuisée pour une autre adresse : requestOtp reste servie pour elle.
        String verifySide = freshAddress();
        for (int i = 0; i < 8; i++) {
            verify(new Pending(UUID.randomUUID(), "123456"), PHONE, "123456", verifySide)
                    .andExpect(status().isUnprocessableEntity());
        }
        verify(new Pending(UUID.randomUUID(), "123456"), PHONE, "123456", verifySide)
                .andExpect(status().isTooManyRequests());
        requestOtp("+221770001460", verifySide).andExpect(status().isAccepted());
    }

    // ---------------------------------------------------------------- outils

    private Pending pending(String phone) {
        OtpRequestCreated created = otp.request(phone, null);
        return new Pending(created.otpRequestId(), sms.lastCode());
    }

    private static String freshAddress() {
        return "198.51.100." + NEXT_ADDRESS.incrementAndGet();
    }

    private ResultActions verify(Pending pending, String phone, String code, String address) throws Exception {
        return mvc.perform(withBody(pending, phone, code, address, null));
    }

    private ResultActions verify(Pending pending, String phone, String code, String address, String idempotencyKey)
            throws Exception {
        return mvc.perform(withBody(pending, phone, code, address, idempotencyKey));
    }

    private static MockHttpServletRequestBuilder withBody(
            Pending pending, String phone, String code, String address, String idempotencyKey) {
        String body = "{\"otpRequestId\":\"" + pending.id() + "\",\"phoneNumber\":\"" + phone + "\",\"code\":\"" + code
                + "\"}";
        MockHttpServletRequestBuilder builder =
                post(VERIFICATIONS).contentType(MediaType.APPLICATION_JSON).content(body).with(from(address));
        return idempotencyKey == null ? builder : builder.header("Idempotency-Key", idempotencyKey);
    }

    private ResultActions requestOtp(String phone, String address) throws Exception {
        return OtpAsync.perform(mvc, post(REQUESTS)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"phoneNumber\":\"" + phone + "\"}")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .with(from(address)));
    }

    /** Adresse vue par le cœur ({@code getRemoteAddr}, celle que transmet le proxy de confiance). */
    private static RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private int count(String tableAndFilter) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju." + tableAndFilter, Integer.class);
    }

    private int failedAttempts(String phone) {
        List<Integer> rows = jdbc.queryForList(
                "SELECT failed_attempts FROM fidju.otp_phone_states WHERE phone_number = ?", Integer.class, phone);
        return rows.isEmpty() ? 0 : rows.get(0);
    }

    private boolean consumed(UUID otpRequestId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT consumed_at IS NOT NULL FROM fidju.otp_requests WHERE id = ?", Boolean.class, otpRequestId));
    }

    private void insertUser(String phone, String roles, boolean enabled) {
        UUID id = UUID.randomUUID();
        Timestamp at = Timestamp.from(OtpTestConfiguration.START.minus(Duration.ofDays(1)));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Test', 'Compte', CAST(? AS varchar(20)[]), ?, ?, ?, ?, ?)",
                id, phone, roles, enabled, at, id, at, id);
    }
}
