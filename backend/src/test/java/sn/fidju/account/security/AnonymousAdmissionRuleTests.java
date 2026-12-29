package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import sn.fidju.account.security.AnonymousRateLimiterTests.TestClock;

/**
 * Règle d'autorisation de {@code requestOtp} et de {@code verifyOtp} : un appel sans compte n'est admis que si le filtre
 * de <em>cette</em> route a posé son attribut. Le filtre compare le chemin brut, l'autorisation s'applique au chemin
 * décodé : sans cet attribut, {@code /verificat%69ons} passerait la règle sans traverser la limite ni la fermeture.
 */
class AnonymousAdmissionRuleTests {

    private static final Authentication ANONYMOUS =
            new AnonymousAuthenticationToken("cle", "anonyme", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));

    private final TestClock clock = new TestClock(Instant.parse("2026-12-17T08:00:00Z"));
    private final ProblemResponses problems = new ProblemResponses(new ObjectMapper());

    private static boolean granted(String attribute, Authentication who, MockHttpServletRequest request) {
        AuthorizationManager<RequestAuthorizationContext> rule = SecurityConfiguration.anonymousAdmittedBy(attribute);
        return rule.check(() -> who, new RequestAuthorizationContext(request)).isGranted();
    }

    @Test
    void aRequestWithoutTheAttributeOfTheRouteIsDenied() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/otp/verificat%69ons");

        assertThat(granted(PassengerLoginAccessFilter.ADMITTED, ANONYMOUS, request)).isFalse();
        assertThat(granted(OtpRequestAccessFilter.ADMITTED, null, request)).isFalse();
    }

    @Test
    void theAttributeOfOneRouteDoesNotOpenTheOther() {
        MockHttpServletRequest verify = new MockHttpServletRequest("POST", "/x");
        verify.setAttribute(PassengerLoginAccessFilter.ADMITTED, Boolean.TRUE);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/x");
        request.setAttribute(OtpRequestAccessFilter.ADMITTED, Boolean.TRUE);

        assertThat(granted(PassengerLoginAccessFilter.ADMITTED, ANONYMOUS, verify)).isTrue();
        assertThat(granted(OtpRequestAccessFilter.ADMITTED, ANONYMOUS, verify)).isFalse();
        assertThat(granted(OtpRequestAccessFilter.ADMITTED, ANONYMOUS, request)).isTrue();
        assertThat(granted(PassengerLoginAccessFilter.ADMITTED, ANONYMOUS, request)).isFalse();
        assertThat(PassengerLoginAccessFilter.ADMITTED).isNotEqualTo(OtpRequestAccessFilter.ADMITTED);
        assertThat(PassengerLoginAccessFilter.ADMITTED).isNotEqualTo(AnonymousAccessFilter.ADMITTED);
    }

    @Test
    void anAuthenticatedCallerIsDeniedEvenWithTheAttribute() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/x");
        request.setAttribute(PassengerLoginAccessFilter.ADMITTED, Boolean.TRUE);

        assertThat(granted(
                        PassengerLoginAccessFilter.ADMITTED,
                        new TestingAuthenticationToken("passager", "n/a", "ROLE_PASSENGER"),
                        request))
                .isFalse();
    }

    /** Route appelée par un serveur sans compte (notification de Wave) : seul un appel sans jeton passe. */
    @Test
    void aRouteWithoutTokenDeniesAnyAuthenticatedCallerAndAdmitsAnonymousOnes() {
        AuthorizationManager<RequestAuthorizationContext> rule = SecurityConfiguration.withoutTokenOnly();
        RequestAuthorizationContext context = new RequestAuthorizationContext(new MockHttpServletRequest("POST", "/x"));
        Authentication passenger = new TestingAuthenticationToken("passager", "n/a", "ROLE_PASSENGER");

        assertThat(rule.check(() -> passenger, context).isGranted()).isFalse();
        assertThat(rule.check(() -> null, context).isGranted()).isTrue();
        assertThat(rule.check(() -> ANONYMOUS, context).isGranted()).isTrue();
    }

    @Test
    void theFiltersPostTheirAttributeOnlyOnTheExactPathAndOnlyWhenAdmitted() throws Exception {
        PassengerLoginAccess verify = new PassengerLoginAccess(
                new PassengerLoginAccessProperties(1, Duration.ofMinutes(1)), clock, () -> true);
        OtpRequestAccess request = new OtpRequestAccess(
                new OtpRequestAccessProperties(1, Duration.ofMinutes(1)), clock, () -> List.of());
        String verifyPath = "/api/v1/auth/otp/verifications";
        String requestPath = "/api/v1/auth/otp/requests";

        // Chemin exact, admis : attribut posé. Seuil dépassé : pas d'attribut.
        assertThat(verifyAdmitted(verify, verifyPath, "203.0.113.50")).isTrue();
        assertThat(verifyAdmitted(verify, verifyPath, "203.0.113.50")).isFalse();
        assertThat(requestAdmitted(request, requestPath, "203.0.113.51")).isTrue();
        assertThat(requestAdmitted(request, requestPath, "203.0.113.51")).isFalse();

        // Autres écritures du chemin : le filtre ne les reconnaît pas, il ne pose rien (la règle les refuse alors).
        for (String path : List.of(
                "/api/v1/auth/otp/verificat%69ons",
                "/api/v1/auth/otp/verifications;x=1",
                "/api/v1/auth/otp/verifications/",
                "/api/v1/auth/otp//verifications")) {
            assertThat(verifyAdmitted(verify, path, "203.0.113.52")).as(path).isFalse();
        }
        for (String path : List.of(
                "/api/v1/auth/otp/reque%73ts",
                "/api/v1/auth/otp/requests;x=1",
                "/api/v1/auth/otp/requests/",
                "/api/v1/auth/otp//requests")) {
            assertThat(requestAdmitted(request, path, "203.0.113.53")).as(path).isFalse();
        }
        // Et le filtre d'une route ne pose pas l'attribut de l'autre.
        MockHttpServletRequest crossed = new MockHttpServletRequest("POST", verifyPath);
        crossed.setRemoteAddr("203.0.113.54");
        new PassengerLoginAccessFilter(verify, problems)
                .doFilter(crossed, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(crossed.getAttribute(OtpRequestAccessFilter.ADMITTED)).isNull();
    }

    private boolean verifyAdmitted(PassengerLoginAccess access, String path, String address) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr(address);
        new PassengerLoginAccessFilter(access, problems)
                .doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        return Boolean.TRUE.equals(request.getAttribute(PassengerLoginAccessFilter.ADMITTED));
    }

    private boolean requestAdmitted(OtpRequestAccess access, String path, String address) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr(address);
        new OtpRequestAccessFilter(access, problems)
                .doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        return Boolean.TRUE.equals(request.getAttribute(OtpRequestAccessFilter.ADMITTED));
    }
}
