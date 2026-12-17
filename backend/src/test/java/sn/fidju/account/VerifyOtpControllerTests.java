package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import sn.fidju.account.PassengerLoginException.Reason;
import sn.fidju.account.VerifyOtpController.OtpVerificationBody;
import sn.fidju.account.VerifyOtpController.TokenResponse;

/**
 * {@code verifyOtp} : chaque statut et chaque corps du contrat, sans contexte Spring (service simulé, contrôleur et
 * gestionnaire d'erreurs réels). Les numéros, codes et jetons sont fictifs.
 */
class VerifyOtpControllerTests {

    private static final String PATH = "/api/v1/auth/otp/verifications";
    private static final String PHONE = "+221770001301";
    private static final String CODE = "482915";
    private static final UUID REQUEST_ID = UUID.fromString("5b0b8a2e-60e5-4f3b-9a43-7a1f0c0d1e11");
    private static final UUID USER_ID = UUID.fromString("c1c2c3c4-0000-4000-8000-0000000000aa");

    private PassengerLoginService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(PassengerLoginService.class);
        mvc = MockMvcBuilders.standaloneSetup(new VerifyOtpController(service))
                .setControllerAdvice(new AccountProblemHandler())
                .build();
    }

    private static String body(String requestId, String phone, String code) {
        StringBuilder json = new StringBuilder("{");
        if (requestId != null) {
            json.append("\"otpRequestId\":\"").append(requestId).append("\",");
        }
        if (phone != null) {
            json.append("\"phoneNumber\":\"").append(phone).append("\",");
        }
        if (code != null) {
            json.append("\"code\":\"").append(code).append("\",");
        }
        if (json.charAt(json.length() - 1) == ',') {
            json.setLength(json.length() - 1);
        }
        return json.append('}').toString();
    }

    private static String validBody() {
        return body(REQUEST_ID.toString(), PHONE, CODE);
    }

    private void whenLoginReturns(PassengerTokens tokens, boolean newAccount) {
        when(service.login(REQUEST_ID, PHONE, CODE)).thenReturn(new PassengerLogin(tokens, USER_ID, newAccount));
    }

    // ---------------------------------------------------------------- 200

    @Test
    void aCorrectCodeGivesTheTokensOfTheContractWithoutCaching() throws Exception {
        whenLoginReturns(new PassengerTokens("acces-1", "renouvellement-1", null, 300, 2_592_000), true);

        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("no-store")))
                .andExpect(header().string(HttpHeaders.PRAGMA, "no-cache"))
                .andExpect(jsonPath("$.accessToken").value("acces-1"))
                .andExpect(jsonPath("$.refreshToken").value("renouvellement-1"))
                .andExpect(jsonPath("$.idToken").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(300))
                .andExpect(jsonPath("$.refreshExpiresIn").value(2_592_000))
                .andExpect(jsonPath("$.userId").value(USER_ID.toString()))
                .andExpect(jsonPath("$.newAccount").value(true));

        verify(service).login(REQUEST_ID, PHONE, CODE);
    }

    @Test
    void anExistingAccountAndAnIdentityTokenAreRenderedAsIs() throws Exception {
        whenLoginReturns(new PassengerTokens("acces-2", "renouvellement-2", "identite-2", 60, 120), false);

        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idToken").value("identite-2"))
                .andExpect(jsonPath("$.newAccount").value(false));
    }

    @Test
    void theBodyHasExactlyTheFieldsOfTokenResponse() throws Exception {
        whenLoginReturns(new PassengerTokens("acces-3", "renouvellement-3", null, 300, 600), false);

        String json = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(JsonPath.<java.util.Map<String, Object>>read(json, "$").keySet())
                .containsExactlyInAnyOrder(
                        "accessToken",
                        "refreshToken",
                        "idToken",
                        "tokenType",
                        "expiresIn",
                        "refreshExpiresIn",
                        "userId",
                        "newAccount");
    }

    @Test
    void anIdempotencyKeyIsIgnoredAndNothingIsRemembered() throws Exception {
        whenLoginReturns(new PassengerTokens("acces-4", "renouvellement-4", null, 300, 600), false);
        String key = UUID.randomUUID().toString();

        for (int i = 0; i < 2; i++) {
            mvc.perform(post(PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Idempotency-Key", key)
                            .content(validBody()))
                    .andExpect(status().isOk())
                    .andExpect(header().doesNotExist("Idempotent-Replayed"));
        }

        // Aucune réponse n'est rejouée : le service est appelé à chaque fois.
        verify(service, times(2)).login(REQUEST_ID, PHONE, CODE);
    }

    @Test
    void anUnknownFieldIsIgnored() throws Exception {
        whenLoginReturns(new PassengerTokens("acces-5", "renouvellement-5", null, 300, 600), false);

        mvc.perform(post(PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody().replace("}", ",\"extra\":1}")))
                .andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- refus du code

    @Test
    void aWrongCodeIs422OtpInvalid() throws Exception {
        when(service.login(any(), any(), any()))
                .thenThrow(OtpException.of(OtpErrorCode.OTP_INVALID, "Code incorrect."));

        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.code").value("OTP_INVALID"))
                .andExpect(jsonPath("$.instance").value(PATH));
    }

    @Test
    void anInvalidRequestIs422OtpExpired() throws Exception {
        when(service.login(any(), any(), any()))
                .thenThrow(OtpException.of(OtpErrorCode.OTP_EXPIRED, "Code expiré ou remplacé : demander un nouveau code."));

        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"));
    }

    @Test
    void aLockedNumberIs429WithRetryAfter() throws Exception {
        when(service.login(any(), any(), any()))
                .thenThrow(OtpException.retryLater(
                        OtpErrorCode.OTP_LOCKED, "Trop d'essais erronés.", Duration.ofSeconds(840)));

        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "840"))
                .andExpect(jsonPath("$.code").value("OTP_LOCKED"));
    }

    @Test
    void aRateLimitedNumberIs429WithRetryAfter() throws Exception {
        when(service.login(any(), any(), any()))
                .thenThrow(OtpException.retryLater(OtpErrorCode.RATE_LIMITED, "Trop de requêtes.", Duration.ofSeconds(30)));

        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "30"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    // ---------------------------------------------------------------- refus après un code correct

    @Test
    void anAccountThatIsNotAPassengerIs403ForbiddenWithoutRoleOrReason() throws Exception {
        when(service.login(any(), any(), any()))
                .thenThrow(new PassengerLoginException(Reason.NOT_A_PASSENGER_ACCOUNT));

        String json = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/forbidden"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(json).doesNotContain("DRIVER", "OPERATOR", "ADMIN", PHONE, CODE);
    }

    @Test
    void aDisabledPassengerIs403AccountDisabled() throws Exception {
        when(service.login(any(), any(), any())).thenThrow(new PassengerLoginException(Reason.ACCOUNT_DISABLED));

        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/account-disabled"))
                .andExpect(jsonPath("$.detail").value("Ce compte est désactivé."));
    }

    @Test
    void aKeycloakFailureIs502WithAFixedTextAndNothingFromKeycloak() throws Exception {
        String leak = "CORPS-KEYCLOAK-" + UUID.randomUUID();
        when(service.login(any(), any(), any()))
                .thenThrow(new KeycloakAdminException(
                        "Keycloak a répondu " + leak, new IllegalStateException("cause " + leak)));

        MockHttpServletResponse response = mvc.perform(
                        post(PATH).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isBadGateway())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.status").value(502))
                .andExpect(jsonPath("$.code").value("IDENTITY_PROVIDER_ERROR"))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/identity-provider-error"))
                .andExpect(jsonPath("$.detail").value(VerifyOtpController.IDENTITY_PROVIDER_DETAIL))
                .andReturn()
                .getResponse();

        assertThat(response.getContentAsString()).doesNotContain(leak, PHONE, CODE);
    }

    @Test
    void aKeycloakRefusalWithAStatusIsAlso502() throws Exception {
        when(service.login(any(), any(), any())).thenThrow(new KeycloakAdminException("refus", 400));

        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("IDENTITY_PROVIDER_ERROR"));
    }

    // ---------------------------------------------------------------- 400

    @Test
    void aMalformedBodyIs400WithoutReachingTheService() throws Exception {
        List<String> bodies = List.of(
                body(null, PHONE, CODE),
                body("pas-un-uuid", PHONE, CODE),
                body("1-1-1-1-1", PHONE, CODE),
                body(REQUEST_ID.toString(), null, CODE),
                body(REQUEST_ID.toString(), "770001301", CODE),
                body(REQUEST_ID.toString(), "+33612345678", CODE),
                body(REQUEST_ID.toString(), PHONE, null),
                body(REQUEST_ID.toString(), PHONE, "123"),
                body(REQUEST_ID.toString(), PHONE, "123456789"),
                body(REQUEST_ID.toString(), PHONE, "12a456"),
                "{}",
                "{\"otpRequestId\":{},\"phoneNumber\":\"" + PHONE + "\",\"code\":\"" + CODE + "\"}",
                "pas du json",
                "");
        for (String json : bodies) {
            String response = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            assertThat(response).as("réponse pour %s", json).doesNotContain(CODE).doesNotContain("770001301");
        }
        verifyNoInteractions(service);
    }

    @Test
    void aWrongFieldIsNamedInTheError() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body(REQUEST_ID.toString(), PHONE, "12")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("code"));
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body("x", PHONE, CODE)))
                .andExpect(jsonPath("$.errors[0].field").value("otpRequestId"));
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body(REQUEST_ID.toString(), "0", CODE)))
                .andExpect(jsonPath("$.errors[0].field").value("phoneNumber"));
    }

    @Test
    void aBodyThatIsNotJsonIs400() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.TEXT_PLAIN).content(validBody()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        verifyNoInteractions(service);
    }

    // ---------------------------------------------------------------- pièces

    @Test
    void theBodyAndTheResponseNeverShowSecretsInTheirStringForm() {
        OtpVerificationBody requestBody = new OtpVerificationBody(REQUEST_ID.toString(), PHONE, CODE);
        assertThat(requestBody.toString()).doesNotContain(CODE, "770001301", REQUEST_ID.toString());

        TokenResponse response = TokenResponse.of(
                new PassengerLogin(new PassengerTokens("acces-secret", "renouvellement-secret", "identite-secret", 1, 2), USER_ID, true));
        assertThat(response.toString()).doesNotContain("acces-secret", "renouvellement-secret", "identite-secret");
    }

    @Test
    void aValidBodyGivesItsParts() {
        OtpVerificationBody requestBody = new OtpVerificationBody(REQUEST_ID.toString().toUpperCase(), PHONE, "1234");

        assertThat(requestBody.requestId()).isEqualTo(REQUEST_ID);
        assertThat(requestBody.phone().value()).isEqualTo(PHONE);
        assertThat(requestBody.validCode()).isEqualTo("1234");
        assertThat(new OtpVerificationBody(null, PHONE, "12345678").validCode()).isEqualTo("12345678");
        assertThatThrownBy(() -> new OtpVerificationBody(null, PHONE, CODE).requestId())
                .isInstanceOf(OtpException.class);
    }
}
