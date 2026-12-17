package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import sn.fidju.account.security.AnonymousRateLimiterTests.TestClock;

/**
 * Limite par adresse IP de {@code verifyOtp}, fermeture de la route (sans limite configurée, sans émetteur de jetons) et
 * indépendance vis-à-vis de {@code requestOtp}, sans contexte Spring. Les adresses sont des adresses de documentation
 * (RFC 5737). Les seuils sont des valeurs d'essai propres aux tests : aucune valeur n'est décidée pour cette limite.
 */
class PassengerLoginAccessTests {

    private static final String PATH = "/api/v1/auth/otp/verifications";
    private static final String REQUEST_PATH = "/api/v1/auth/otp/requests";

    private final TestClock clock = new TestClock(Instant.parse("2026-12-16T08:00:00Z"));
    private final ProblemResponses problems = new ProblemResponses(new ObjectMapper());

    private PassengerLoginAccess access(Integer limit, Duration window, boolean issuer) {
        return new PassengerLoginAccess(new PassengerLoginAccessProperties(limit, window), clock, () -> issuer);
    }

    private MockHttpServletResponse call(PassengerLoginAccess access, String method, String path, String address)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(address);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new PassengerLoginAccessFilter(access, problems).doFilter(request, response, chain);
        if (chain.getRequest() != null) {
            response.setStatus(299); // la requête a traversé le filtre
        }
        return response;
    }

    @Test
    void anAddressIsAdmittedUpToItsThresholdThenRefusedWithRetryAfter() throws Exception {
        PassengerLoginAccess access = access(2, Duration.ofMinutes(1), true);

        assertThat(call(access, "POST", PATH, "203.0.113.1").getStatus()).isEqualTo(299);
        assertThat(call(access, "POST", PATH, "203.0.113.1").getStatus()).isEqualTo(299);
        clock.advance(Duration.ofSeconds(20));
        MockHttpServletResponse refused = call(access, "POST", PATH, "203.0.113.1");

        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(refused.getHeader("Retry-After")).isEqualTo("40");
        assertThat(refused.getContentAsString()).contains("\"code\":\"RATE_LIMITED\"");
        // Une autre adresse n'est pas touchée ; la fenêtre écoulée, la première est de nouveau admise.
        assertThat(call(access, "POST", PATH, "203.0.113.2").getStatus()).isEqualTo(299);
        clock.advance(Duration.ofSeconds(41));
        assertThat(call(access, "POST", PATH, "203.0.113.1").getStatus()).isEqualTo(299);
    }

    @Test
    void aRouteWithoutPerAddressLimitStaysClosed() throws Exception {
        PassengerLoginAccess access = access(null, null, true);

        assertThat(access.isOpen()).isFalse();
        MockHttpServletResponse response = call(access, "POST", PATH, "203.0.113.3");
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"code\":\"UNAUTHENTICATED\"");
        assertThatThrownBy(() -> access.admit("203.0.113.3")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aRouteWithOnlyOneOfTheTwoSettingsStaysClosed() throws Exception {
        assertThat(access(5, null, true).isOpen()).isFalse();
        assertThat(access(null, Duration.ofMinutes(1), true).isOpen()).isFalse();
        assertThat(call(access(5, null, true), "POST", PATH, "203.0.113.30").getStatus()).isEqualTo(401);
    }

    @Test
    void aRouteWithoutTokenIssuerStaysClosedEvenWithItsLimit() throws Exception {
        PassengerLoginAccess access = access(5, Duration.ofMinutes(1), false);

        assertThat(access.isOpen()).isFalse();
        MockHttpServletResponse response = call(access, "POST", PATH, "203.0.113.4");
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"code\":\"UNAUTHENTICATED\"");
        assertThat(response.getHeader("Retry-After")).isNull();
    }

    @Test
    void aClosedRouteCountsNothing() throws Exception {
        AtomicBoolean issuer = new AtomicBoolean(false);
        PassengerLoginAccess access = new PassengerLoginAccess(
                new PassengerLoginAccessProperties(1, Duration.ofMinutes(1)), clock, issuer::get);

        for (int i = 0; i < 5; i++) {
            assertThat(call(access, "POST", PATH, "203.0.113.5").getStatus()).isEqualTo(401);
        }
        issuer.set(true);

        // Les refus de la route fermée n'ont rien compté : le premier appel ouvert est admis, le second est limité.
        assertThat(call(access, "POST", PATH, "203.0.113.5").getStatus()).isEqualTo(299);
        assertThat(call(access, "POST", PATH, "203.0.113.5").getStatus()).isEqualTo(429);
    }

    @Test
    void aTokenIsForbiddenBeforeTheClosedRouteCheckAndNothingIsCounted() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("tablette", "n/a", "ROLE_TABLET"));
        try {
            // route fermée : 403, pas 401
            MockHttpServletResponse closed = call(access(null, null, false), "POST", PATH, "198.51.100.40");
            assertThat(closed.getStatus()).isEqualTo(403);
            assertThat(closed.getContentAsString()).contains("\"code\":\"FORBIDDEN\"");
            // route ouverte : 403 aussi, quel que soit le rôle, et la limite par adresse n'est pas consommée
            PassengerLoginAccess open = access(1, Duration.ofMinutes(1), true);
            assertThat(call(open, "POST", PATH, "198.51.100.41").getStatus()).isEqualTo(403);
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("passager", "n/a", "ROLE_PASSENGER"));
            assertThat(call(open, "POST", PATH, "198.51.100.41").getStatus()).isEqualTo(403);
            SecurityContextHolder.clearContext();
            assertThat(call(open, "POST", PATH, "198.51.100.41").getStatus()).isEqualTo(299);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void onlyThePostOnTheExactPathIsConcerned() throws Exception {
        PassengerLoginAccess access = access(1, Duration.ofMinutes(1), true);
        assertThat(call(access, "POST", PATH, "203.0.113.6").getStatus()).isEqualTo(299);

        // Même adresse, seuil atteint : les autres méthodes et chemins ne sont ni comptés ni refusés par ce filtre.
        assertThat(call(access, "GET", PATH, "203.0.113.6").getStatus()).isEqualTo(299);
        assertThat(call(access, "POST", PATH + "/autre", "203.0.113.6").getStatus()).isEqualTo(299);
        assertThat(call(access, "POST", REQUEST_PATH, "203.0.113.6").getStatus()).isEqualTo(299);
        assertThat(call(access, "POST", PATH, "203.0.113.6").getStatus()).isEqualTo(429);
    }

    @Test
    void theLimitIsIndependentFromTheOneOfRequestOtp() throws Exception {
        PassengerLoginAccess verify = access(2, Duration.ofMinutes(1), true);
        OtpRequestAccess request = new OtpRequestAccess(
                new OtpRequestAccessProperties(2, Duration.ofMinutes(1)), clock, () -> java.util.List.of());
        String address = "203.0.113.7";

        // Seuil de verifyOtp atteint pour cette adresse.
        assertThat(call(verify, "POST", PATH, address).getStatus()).isEqualTo(299);
        assertThat(call(verify, "POST", PATH, address).getStatus()).isEqualTo(299);
        assertThat(call(verify, "POST", PATH, address).getStatus()).isEqualTo(429);

        // requestOtp, même adresse, est intacte : deux appels admis, le troisième limité par son propre compteur.
        assertThat(callRequest(request, address)).isEqualTo(299);
        assertThat(callRequest(request, address)).isEqualTo(299);
        assertThat(callRequest(request, address)).isEqualTo(429);

        // Et la limite de requestOtp, épuisée, ne touche pas une autre adresse de verifyOtp.
        assertThat(call(verify, "POST", PATH, "203.0.113.8").getStatus()).isEqualTo(299);
    }

    private int callRequest(OtpRequestAccess access, String address) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", REQUEST_PATH);
        request.setRemoteAddr(address);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new OtpRequestAccessFilter(access, problems).doFilter(request, response, chain);
        return chain.getRequest() != null ? 299 : response.getStatus();
    }

    @Test
    void propertiesRefuseValuesOutOfBoundsAndNameThem() {
        assertThatThrownBy(() -> new PassengerLoginAccessProperties(0, Duration.ofMinutes(1)))
                .hasMessageContaining("fidju.anonymous-access.verify-otp.per-ip-limit");
        assertThatThrownBy(() -> new PassengerLoginAccessProperties(1, Duration.ZERO))
                .hasMessageContaining("fidju.anonymous-access.verify-otp.per-ip-window");
        assertThatThrownBy(() -> new PassengerLoginAccessProperties(1, Duration.ofSeconds(-1)))
                .hasMessageContaining("fidju.anonymous-access.verify-otp.per-ip-window");
        assertThat(new PassengerLoginAccessProperties(null, null).missing())
                .containsExactly(
                        "fidju.anonymous-access.verify-otp.per-ip-limit",
                        "fidju.anonymous-access.verify-otp.per-ip-window");
        assertThat(new PassengerLoginAccessProperties(3, null).missing())
                .containsExactly("fidju.anonymous-access.verify-otp.per-ip-window");
        assertThat(new PassengerLoginAccessProperties(3, Duration.ofMinutes(1)).missing()).isEmpty();
    }
}
