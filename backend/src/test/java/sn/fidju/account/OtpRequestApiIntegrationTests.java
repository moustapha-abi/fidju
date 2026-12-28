package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static sn.fidju.account.OtpServiceIntegrationTests.wrong;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * {@code requestOtp} de bout en bout (L1-ACC-01, anomalie #512, partie 1) : sécurité réelle, contrôleur, idempotence,
 * service, vraie base PostgreSQL (Testcontainers), horloge réglable et faux fournisseur SMS qui garde les codes.
 *
 * <p>Valeurs d'essai propres au test, pas des valeurs décidées (question 10 du contrat) : 6 appels par adresse et par
 * heure, limite globale de SMS très haute, délai avant renvoi de 60 secondes, attente minimale de 150 ms. Chaque test
 * utilise sa propre adresse (adresses de documentation, RFC 5737) et ses propres numéros.
 */
@SpringBootTest(
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            "fidju.anonymous-access.request-otp.per-ip-limit=6",
            "fidju.anonymous-access.request-otp.per-ip-window=1h",
            "fidju.account.otp.global-sms-limit=100000",
            "fidju.account.otp.global-sms-window=1h",
            "fidju.account.otp.resend-delay=60s",
            "fidju.account.otp.min-response-time=150ms",
            "logging.level.sn.fidju=DEBUG",
            "logging.level.org.hibernate.SQL=DEBUG"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, OtpTestConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class OtpRequestApiIntegrationTests {

    private static final String REQUESTS = "/api/v1/auth/otp/requests";
    private static final String KEY = "Idempotency-Key";

    private static final String UNKNOWN_PHONE = "+221770000601";
    private static final String PASSENGER_PHONE = "+221770000602";
    private static final String DRIVER_PHONE = "+221770000603";
    private static final String BACK_OFFICE_PHONE = "+221770000604";
    private static final String OTHER_PHONE = "+221770000605";

    private static final Duration RESEND_DELAY = Duration.ofSeconds(60);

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

    @BeforeEach
    void reset() {
        deleteAll();
        clock.set(OtpTestConfiguration.START);
        sms.clear();
        insertUser(PASSENGER_PHONE, "PASSENGER");
        insertUser(DRIVER_PHONE, "DRIVER");
        insertUser(BACK_OFFICE_PHONE, "OPERATOR,SUPPORT");
    }

    private void deleteAll() {
        jdbc.update("DELETE FROM fidju.otp_requests");
        jdbc.update("DELETE FROM fidju.otp_phone_states");
        jdbc.update("DELETE FROM fidju.account_idempotent_requests");
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
    }

    // ---------------------------------------------------------------- succès, sans jeton

    @Test
    void aRequestWithoutAnyTokenIsServedWithTheContractBody() throws Exception {
        String key = newKey();

        MockHttpServletResponse response = request(UNKNOWN_PHONE, "fr", key, "203.0.113.20")
                .andExpect(status().isAccepted())
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.otpRequestId").value(org.hamcrest.Matchers.matchesPattern(
                        "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")))
                .andReturn()
                .getResponse();

        String body = response.getContentAsString();
        assertThat(Instant.parse(JsonPath.read(body, "$.expiresAt")))
                .isEqualTo(OtpTestConfiguration.START.plus(Duration.ofMinutes(5)));
        assertThat(Instant.parse(JsonPath.read(body, "$.resendAvailableAt")))
                .isEqualTo(OtpTestConfiguration.START.plus(RESEND_DELAY));
        assertThat(sms.sent()).singleElement().satisfies(sent -> {
            assertThat(sent.recipient().value()).isEqualTo(UNKNOWN_PHONE);
            assertThat(sent.digits()).matches("[0-9]{6}");
        });
        assertThat(count("otp_requests")).isEqualTo(1);
        assertThat(count("account_idempotent_requests")).isEqualTo(1);
    }

    @Test
    void anInvalidTokenIsRefusedAsOnEveryOtherRoute() throws Exception {
        mvc.perform(withBody(UNKNOWN_PHONE, "fr", newKey(), "203.0.113.21")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer pas-un-jeton"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        assertThat(sms.sent()).isEmpty();
        assertThat(count("otp_requests")).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"TABLET", "PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void aValidTokenOfAnyRoleIsForbiddenBecauseNoRoleIsAdmitted(String role) throws Exception {
        TestTablets.ensureRoleTablet(jdbc);

        mvc.perform(withBody(UNKNOWN_PHONE, "fr", newKey(), "203.0.113.22")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(sms.sent()).isEmpty();
        assertThat(count("otp_requests")).isZero();
        assertThat(count("account_idempotent_requests")).isZero();
    }

    @Test
    void onlyThePostOfRequestOtpIsOpenWithoutToken() throws Exception {
        mvc.perform(get(REQUESTS)).andExpect(status().isUnauthorized());
        // verifyOtp est fermée dans ce contexte (ni clé de signature du ticket, ni limite par adresse pour elle) : 401.
        mvc.perform(post("/api/v1/auth/otp/verifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"otpRequestId\":\"" + UUID.randomUUID() + "\",\"phoneNumber\":\"" + UNKNOWN_PHONE
                                + "\",\"code\":\"123456\"}"))
                .andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- même réponse quel que soit le compte

    @Test
    void theResponseIsTheSameWhateverTheAccountAndItsRole() throws Exception {
        List<String> phones = List.of(UNKNOWN_PHONE, PASSENGER_PHONE, DRIVER_PHONE, BACK_OFFICE_PHONE);
        String reference = null;
        for (String phone : phones) {
            MockHttpServletResponse response = request(phone, "fr", newKey(), "203.0.113.23")
                    .andExpect(status().isAccepted())
                    .andReturn()
                    .getResponse();
            String shape = response.getContentType() + "|" + fieldNames(response.getContentAsString()) + "|"
                    + JsonPath.<String>read(response.getContentAsString(), "$.expiresAt") + "|"
                    + JsonPath.<String>read(response.getContentAsString(), "$.resendAvailableAt") + "|"
                    + response.getHeaderNames().stream().sorted().toList();
            if (reference == null) {
                reference = shape;
            }
            assertThat(shape).as("réponse pour un numéro de ce type").isEqualTo(reference);
        }
    }

    @Test
    void noCodeIsSentToADriverOrBackOfficeNumberButTheRequestIsRecorded() throws Exception {
        request(DRIVER_PHONE, "fr", newKey(), "203.0.113.24").andExpect(status().isAccepted());
        request(BACK_OFFICE_PHONE, "fr", newKey(), "203.0.113.24").andExpect(status().isAccepted());
        request(PASSENGER_PHONE, "fr", newKey(), "203.0.113.24").andExpect(status().isAccepted());

        assertThat(sms.sent()).singleElement().satisfies(sent ->
                assertThat(sent.recipient().value()).isEqualTo(PASSENGER_PHONE));
        assertThat(count("otp_requests")).isEqualTo(3);
    }

    @Test
    void aStaffNumberReceivesTheSameRefusalsAsAPassenger() throws Exception {
        for (String phone : List.of(PASSENGER_PHONE, DRIVER_PHONE)) {
            clock.set(OtpTestConfiguration.START);
            String address = "203.0.113." + (phone.equals(DRIVER_PHONE) ? 25 : 26);

            request(phone, "fr", newKey(), address).andExpect(status().isAccepted());
            request(phone, "fr", newKey(), address)
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("OTP_RESEND_TOO_SOON"))
                    .andExpect(header().string(HttpHeaders.RETRY_AFTER, "60"));
            clock.advance(RESEND_DELAY.plusSeconds(1));
            request(phone, "fr", newKey(), address).andExpect(status().isAccepted());
            clock.advance(RESEND_DELAY.plusSeconds(1));
            request(phone, "fr", newKey(), address).andExpect(status().isAccepted());
            clock.advance(RESEND_DELAY.plusSeconds(1));
            // 4e demande de l'heure : limite par numéro (3 par heure, ADR 0031) ; sortie de la 1re demande à 3600 s.
            request(phone, "fr", newKey(), address)
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                    .andExpect(header().string(HttpHeaders.RETRY_AFTER, "3417"));
        }
    }

    @Test
    void theResponseTimeDoesNotDependOnTheRole() throws Exception {
        long minimumNanos = Duration.ofMillis(150).toNanos();
        for (String phone : List.of(UNKNOWN_PHONE, PASSENGER_PHONE, DRIVER_PHONE, BACK_OFFICE_PHONE)) {
            long started = System.nanoTime();
            request(phone, "fr", newKey(), "203.0.113.27").andExpect(status().isAccepted());
            assertThat(System.nanoTime() - started).as("durée de la demande").isGreaterThanOrEqualTo(minimumNanos);
        }
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void aReplayWithTheSameKeyReturnsTheOriginalResponseWithoutSendingAnything() throws Exception {
        String key = newKey();
        String first = request(UNKNOWN_PHONE, "fr", key, "203.0.113.30")
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();

        for (int i = 0; i < 3; i++) {
            request(UNKNOWN_PHONE, "fr", key, "203.0.113.30")
                    .andExpect(status().isAccepted())
                    .andExpect(header().string("Idempotent-Replayed", "true"))
                    .andExpect(result -> assertThat(result.getResponse().getContentAsString()).isEqualTo(first));
        }

        assertThat(sms.sent()).hasSize(1);
        assertThat(count("otp_requests")).isEqualTo(1);
        assertThat(count("account_idempotent_requests")).isEqualTo(1);
    }

    @Test
    void replaysDoNotCountInThePerNumberLimit() throws Exception {
        String key = newKey();
        request(UNKNOWN_PHONE, "fr", key, "203.0.113.31").andExpect(status().isAccepted());
        // 3 rejeux, puis 2 vraies demandes : si les rejeux comptaient, la 3e demande servie dépasserait 3 par heure.
        request(UNKNOWN_PHONE, "fr", key, "203.0.113.31").andExpect(status().isAccepted());
        request(UNKNOWN_PHONE, "fr", key, "203.0.113.31").andExpect(status().isAccepted());
        request(UNKNOWN_PHONE, "fr", key, "203.0.113.31").andExpect(status().isAccepted());
        clock.advance(RESEND_DELAY.plusSeconds(1));
        request(UNKNOWN_PHONE, "fr", newKey(), "203.0.113.32").andExpect(status().isAccepted());
        clock.advance(RESEND_DELAY.plusSeconds(1));
        request(UNKNOWN_PHONE, "fr", newKey(), "203.0.113.32").andExpect(status().isAccepted());

        assertThat(count("otp_requests")).isEqualTo(3);
    }

    @Test
    void theKeyIsTiedToTheNumber() throws Exception {
        String key = newKey();
        request(UNKNOWN_PHONE, "fr", key, "203.0.113.33").andExpect(status().isAccepted());

        // Même clé pour un autre numéro : une autre demande, traitée (aucune réponse d'un autre numéro n'est rejouée).
        request(OTHER_PHONE, "fr", key, "203.0.113.33")
                .andExpect(status().isAccepted())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));

        assertThat(sms.sent()).hasSize(2);
    }

    @Test
    void theSameKeyWithAnotherLanguageIsRefusedAndNothingIsProcessed() throws Exception {
        String key = newKey();
        request(UNKNOWN_PHONE, "fr", key, "203.0.113.34").andExpect(status().isAccepted());

        request(UNKNOWN_PHONE, "wo", key, "203.0.113.34")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        assertThat(sms.sent()).hasSize(1);
    }

    @Test
    void aMissingKeyIsRefused() throws Exception {
        request(UNKNOWN_PHONE, "fr", null, "203.0.113.35")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_MISSING"))
                .andExpect(jsonPath("$.status").value(400));

        assertThat(sms.sent()).isEmpty();
        assertThat(count("otp_requests")).isZero();
        assertThat(count("account_idempotent_requests")).isZero();
    }

    @Test
    void aKeyThatIsNotAUuidIsRefused() throws Exception {
        request(UNKNOWN_PHONE, "fr", "pas-un-uuid", "203.0.113.36")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(sms.sent()).isEmpty();
    }

    // ---------------------------------------------------------------- corps invalide

    @Test
    void anInvalidNumberIsRefusedWithoutMemorizingAnything() throws Exception {
        String key = newKey();
        request("0770000601", "fr", key, "203.0.113.37")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("phoneNumber"))
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .doesNotContain("0770000601"));

        // La clé n'est pas consommée par un corps invalide : la requête corrigée est traitée.
        request(UNKNOWN_PHONE, "fr", key, "203.0.113.37").andExpect(status().isAccepted());
        assertThat(count("account_idempotent_requests")).isEqualTo(1);
    }

    @Test
    void anUnknownLanguageAndAMissingBodyAreRefused() throws Exception {
        request(UNKNOWN_PHONE, "en", newKey(), "203.0.113.38")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("language"));
        mvc.perform(post(REQUESTS).header(KEY, newKey()).contentType(MediaType.APPLICATION_JSON).content("")
                        .with(from("203.0.113.38")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(sms.sent()).isEmpty();
    }

    // ---------------------------------------------------------------- 429, jamais mémorisés

    @Test
    void aResendTooSoonIsRefusedWithRetryAfterAndIsNotMemorized() throws Exception {
        request(UNKNOWN_PHONE, "fr", newKey(), "203.0.113.40").andExpect(status().isAccepted());
        String key = newKey();

        request(UNKNOWN_PHONE, "fr", key, "203.0.113.40")
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("OTP_RESEND_TOO_SOON"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "60"));
        assertThat(count("account_idempotent_requests")).isEqualTo(1);

        // Un renvoi avec la même clé est traité de nouveau, pas rejoué.
        clock.advance(RESEND_DELAY.plusSeconds(1));
        request(UNKNOWN_PHONE, "fr", key, "203.0.113.40")
                .andExpect(status().isAccepted())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
        assertThat(sms.sent()).hasSize(2);
    }

    @Test
    void aLockedNumberIsRefusedWithoutCodeNorSmsAndIsNotMemorized() throws Exception {
        OtpRequestCreated created = otp.request(UNKNOWN_PHONE, null);
        String code = sms.lastCode();
        sms.clear();
        for (int i = 0; i < 5; i++) {
            try {
                otp.verify(created.otpRequestId(), UNKNOWN_PHONE, wrong(code));
            } catch (OtpException expected) {
                // OTP_INVALID aux quatre premiers essais, OTP_LOCKED au cinquième
            }
        }
        String key = newKey();

        // Blocage de 15 minutes (ADR 0031) posé à l'instant du cinquième essai : il reste 900 secondes.
        request(UNKNOWN_PHONE, "fr", key, "203.0.113.41")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("OTP_LOCKED"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "900"));

        assertThat(sms.sent()).isEmpty();
        assertThat(count("otp_requests")).isEqualTo(1);
        assertThat(count("account_idempotent_requests")).isZero();

        // Fin du blocage : la même clé est traitée de nouveau.
        clock.advance(Duration.ofMinutes(16));
        request(UNKNOWN_PHONE, "fr", key, "203.0.113.41")
                .andExpect(status().isAccepted())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
    }

    @Test
    void thePerAddressLimitCountsEveryCallReplaysAndRefusalsIncluded() throws Exception {
        String address = "203.0.113.42";
        String key = newKey();
        request(UNKNOWN_PHONE, "fr", key, address).andExpect(status().isAccepted());
        request(UNKNOWN_PHONE, "fr", key, address).andExpect(header().string("Idempotent-Replayed", "true"));
        request(UNKNOWN_PHONE, "fr", null, address).andExpect(status().isBadRequest());
        request("pas-un-numero", "fr", newKey(), address).andExpect(status().isBadRequest());
        request(UNKNOWN_PHONE, "fr", key, address).andExpect(header().string("Idempotent-Replayed", "true"));
        request(UNKNOWN_PHONE, "fr", key, address).andExpect(header().string("Idempotent-Replayed", "true"));

        request(UNKNOWN_PHONE, "fr", key, address)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "3600"));

        // Une autre adresse n'est pas touchée ; rien n'a été mémorisé en plus.
        request(OTHER_PHONE, "fr", newKey(), "203.0.113.43").andExpect(status().isAccepted());
        assertThat(count("account_idempotent_requests")).isEqualTo(2);
    }

    // ---------------------------------------------------------------- fournisseur SMS (asynchrone, ADR 0076)

    /**
     * Échec du fournisseur ou refus de la politique d'envoi (liste fermée de la recette) : l'envoi est asynchrone, donc la
     * réponse est celle d'un succès, au mot près hors l'identifiant de la demande ; la demande est enregistrée et sa
     * réponse mémorisée comme une autre (un rejeu la renvoie sans rien envoyer de plus). Aucune réponse 5xx.
     */
    /** B2 : le code ne passe jamais par un événement, donc rien n'est inscrit au registre des publications. */
    @Test
    void aServedRequestAddsNoRowToTheEventPublicationRegistry() throws Exception {
        int before = count("event_publication");

        request(PASSENGER_PHONE, "fr", newKey(), "203.0.113.46").andExpect(status().isAccepted());
        request(DRIVER_PHONE, "fr", newKey(), "203.0.113.46").andExpect(status().isAccepted());
        assertThat(sms.sent()).hasSize(1);

        assertThat(count("event_publication")).isEqualTo(before);
    }

    @Test
    void aProviderFailureAndARefusedNumberGetTheSameResponseAsASuccess() throws Exception {
        String success = request(PASSENGER_PHONE, "fr", newKey(), "203.0.113.44")
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String key = newKey();

        sms.failNextSend(new OtpSendException());
        MockHttpServletResponse failure = request(UNKNOWN_PHONE, "fr", key, "203.0.113.44")
                .andExpect(status().isAccepted())
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
                .andReturn()
                .getResponse();
        assertThat(sms.failedCodes()).hasSize(1);
        assertThat(sms.sent()).hasSize(1);
        assertThat(count("otp_requests")).isEqualTo(2);
        assertThat(count("account_idempotent_requests")).isEqualTo(2);
        assertThat(withoutRequestId(failure.getContentAsString())).isEqualTo(withoutRequestId(success));

        // Numéro hors de la liste fermée de la recette (ADR 0062, décision 4) : même réponse, au mot près.
        sms.refuseNextAuthorization();
        String refused = request(OTHER_PHONE, "fr", newKey(), "203.0.113.44")
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(withoutRequestId(refused)).isEqualTo(withoutRequestId(success));
        assertThat(sms.sent()).hasSize(1);
        assertThat(count("otp_requests")).isEqualTo(3);
        assertThat(failure.getContentAsString()).doesNotContain(UNKNOWN_PHONE);

        // La réponse est mémorisée : un rejeu la renvoie, sans nouvel envoi ni nouvelle demande.
        request(UNKNOWN_PHONE, "fr", key, "203.0.113.44")
                .andExpect(status().isAccepted())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        assertThat(sms.sent()).hasSize(1);
        assertThat(count("otp_requests")).isEqualTo(3);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void neitherTheCodeNorTheFullNumberReachTheLogsOrTheErrorResponses(CapturedOutput output) throws Exception {
        String address = "203.0.113.45";
        String key = newKey();
        request(PASSENGER_PHONE, "fr", key, address).andExpect(status().isAccepted());
        String code = sms.lastCode();
        request(PASSENGER_PHONE, "fr", key, address).andExpect(status().isAccepted());
        String tooSoon = request(PASSENGER_PHONE, "fr", newKey(), address)
                .andExpect(status().isTooManyRequests())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String invalid = request("0770000602", "fr", newKey(), address)
                .andExpect(status().isBadRequest())
                .andReturn()
                .getResponse()
                .getContentAsString();
        request(DRIVER_PHONE, "fr", newKey(), address).andExpect(status().isAccepted());
        sms.failNextSend(new OtpSendException());
        String failure = request(UNKNOWN_PHONE, "fr", newKey(), address)
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        // Attend la fin de l'envoi asynchrone (échoué) avant de lire les journaux.
        assertThat(sms.failedCodes()).hasSize(1);

        assertThat(output.getAll())
                .doesNotContain(PASSENGER_PHONE, DRIVER_PHONE, UNKNOWN_PHONE, "0770000602")
                .doesNotContain("code=" + code)
                .doesNotContain("\"" + code + "\"");
        assertThat(output.getAll()).doesNotContain("+22177");
        for (String body : List.of(tooSoon, invalid, failure)) {
            assertThat(body).doesNotContain(PASSENGER_PHONE, UNKNOWN_PHONE, "0770000602", code);
        }
    }

    // ---------------------------------------------------------------- outils

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private ResultActions request(String phone, String language, String key, String address) throws Exception {
        return OtpAsync.perform(mvc, withBody(phone, language, key, address));
    }

    private static MockHttpServletRequestBuilder withBody(String phone, String language, String key, String address) {
        String body = language == null
                ? "{\"phoneNumber\":\"" + phone + "\"}"
                : "{\"phoneNumber\":\"" + phone + "\",\"language\":\"" + language + "\"}";
        MockHttpServletRequestBuilder builder =
                post(REQUESTS).contentType(MediaType.APPLICATION_JSON).content(body).with(from(address));
        return key == null ? builder : builder.header(KEY, key);
    }

    /** Adresse vue par le cœur ({@code getRemoteAddr}, celle que transmet le proxy de confiance). */
    private static org.springframework.test.web.servlet.request.RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    /** Corps de réponse sans l'identifiant de la demande, seule valeur propre à chaque appel sous horloge figée. */
    private static String withoutRequestId(String json) {
        return json.replaceAll("\"otpRequestId\":\"[0-9a-f-]{36}\"", "\"otpRequestId\":\"-\"");
    }

    private static String fieldNames(String json) {
        return JsonPath.<java.util.Map<String, Object>>read(json, "$").keySet().stream().sorted().toList().toString();
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM fidju." + table, Integer.class);
    }

    private void insertUser(String phone, String roles) {
        UUID id = UUID.randomUUID();
        Timestamp at = Timestamp.from(OtpTestConfiguration.START.minus(Duration.ofDays(1)));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, 'Test', 'Compte', CAST(string_to_array(?, ',') AS varchar(20)[]), true, ?,"
                        + " ?, ?, ?)",
                id, phone, roles, at, id, at, id);
    }
}
