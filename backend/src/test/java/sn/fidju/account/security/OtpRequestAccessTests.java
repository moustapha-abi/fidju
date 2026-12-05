package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import sn.fidju.account.security.AnonymousRateLimiterTests.TestClock;

/**
 * Limite par adresse IP de {@code requestOtp} et fermeture de la route sans configuration, sans contexte Spring. Les
 * adresses sont des adresses de documentation (RFC 5737).
 */
class OtpRequestAccessTests {

    private static final String PATH = "/api/v1/auth/otp/requests";
    private static final List<String> NO_MISSING = List.of();
    private static final List<String> GLOBAL_MISSING =
            List.of("fidju.account.otp.global-sms-limit", "fidju.account.otp.global-sms-window");

    private final TestClock clock = new TestClock(Instant.parse("2026-12-01T08:00:00Z"));
    private final ProblemResponses problems = new ProblemResponses(new ObjectMapper());

    private OtpRequestAccess access(Integer limit, Duration window, List<String> globalMissing) {
        return new OtpRequestAccess(new OtpRequestAccessProperties(limit, window), clock, () -> globalMissing);
    }

    private MockHttpServletResponse call(OtpRequestAccess access, String method, String path, String address)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(address);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new OtpRequestAccessFilter(access, problems).doFilter(request, response, chain);
        if (chain.getRequest() != null) {
            response.setStatus(299); // la requête a traversé le filtre
        }
        return response;
    }

    @Test
    void anAddressIsAdmittedUpToItsThresholdThenRefusedWithRetryAfter() throws Exception {
        OtpRequestAccess access = access(2, Duration.ofMinutes(1), NO_MISSING);

        assertThat(call(access, "POST", PATH, "203.0.113.1").getStatus()).isEqualTo(299);
        assertThat(call(access, "POST", PATH, "203.0.113.1").getStatus()).isEqualTo(299);
        clock.advance(Duration.ofSeconds(20));
        MockHttpServletResponse refused = call(access, "POST", PATH, "203.0.113.1");

        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(refused.getHeader("Retry-After")).isEqualTo("40");
        assertThat(refused.getContentAsString()).contains("\"code\":\"RATE_LIMITED\"");
        assertThat(call(access, "POST", PATH, "203.0.113.2").getStatus()).isEqualTo(299);
    }

    @Test
    void aRouteWithoutPerAddressLimitStaysClosed() throws Exception {
        OtpRequestAccess access = access(null, null, NO_MISSING);

        assertThat(access.isOpen()).isFalse();
        MockHttpServletResponse response = call(access, "POST", PATH, "203.0.113.3");
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"code\":\"UNAUTHENTICATED\"");
        assertThatThrownBy(() -> access.admit("203.0.113.3")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aRouteWithoutGlobalSmsLimitStaysClosed() throws Exception {
        OtpRequestAccess access = access(5, Duration.ofMinutes(1), GLOBAL_MISSING);

        assertThat(access.isOpen()).isFalse();
        assertThat(call(access, "POST", PATH, "203.0.113.4").getStatus()).isEqualTo(401);
    }

    @Test
    void aTabletTokenIsForbiddenBeforeTheClosedRouteCheckAndTheBody() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("tablette", "n/a", "ROLE_TABLET"));
        try {
            // route fermée (limites absentes) : 403, pas 401
            MockHttpServletResponse closed = call(access(null, null, GLOBAL_MISSING), "POST", PATH, "198.51.100.40");
            assertThat(closed.getStatus()).isEqualTo(403);
            assertThat(closed.getContentAsString()).contains("\"code\":\"FORBIDDEN\"");
            // route ouverte : 403 aussi, et la limite par adresse n'est pas consommée
            OtpRequestAccess open = access(1, Duration.ofMinutes(1), NO_MISSING);
            assertThat(call(open, "POST", PATH, "198.51.100.41").getStatus()).isEqualTo(403);
            SecurityContextHolder.clearContext();
            assertThat(call(open, "POST", PATH, "198.51.100.41").getStatus()).isEqualTo(299);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void onlyThePostOnTheExactPathIsConcerned() throws Exception {
        OtpRequestAccess access = access(1, Duration.ofMinutes(1), NO_MISSING);
        assertThat(call(access, "POST", PATH, "203.0.113.5").getStatus()).isEqualTo(299);

        // Même adresse, seuil atteint : les autres méthodes et chemins ne sont ni comptés ni refusés par ce filtre.
        assertThat(call(access, "GET", PATH, "203.0.113.5").getStatus()).isEqualTo(299);
        assertThat(call(access, "POST", PATH + "/autre", "203.0.113.5").getStatus()).isEqualTo(299);
        assertThat(call(access, "POST", "/api/v1/auth/otp/verifications", "203.0.113.5").getStatus())
                .isEqualTo(299);
        assertThat(call(access, "POST", PATH, "203.0.113.5").getStatus()).isEqualTo(429);
    }

    @Test
    void thePerAddressLimiterHasNoGlobalCounter() {
        AnonymousRateLimiter limiter =
                AnonymousRateLimiter.perAddressOnly(clock, 1, Duration.ofMinutes(1));

        for (int i = 0; i < 200; i++) {
            assertThat(limiter.tryAcquire("198.51.100." + (i % 250)).allowed()).as("adresse %d", i).isTrue();
        }
        assertThat(limiter.tryAcquire("198.51.100.0").allowed()).isFalse();
    }

    @Test
    void propertiesRefuseValuesOutOfBoundsAndNameThem() {
        assertThatThrownBy(() -> new OtpRequestAccessProperties(0, Duration.ofMinutes(1)))
                .hasMessageContaining("fidju.anonymous-access.request-otp.per-ip-limit");
        assertThatThrownBy(() -> new OtpRequestAccessProperties(1, Duration.ZERO))
                .hasMessageContaining("fidju.anonymous-access.request-otp.per-ip-window");
        assertThat(new OtpRequestAccessProperties(null, null).missing())
                .containsExactly(
                        "fidju.anonymous-access.request-otp.per-ip-limit",
                        "fidju.anonymous-access.request-otp.per-ip-window");
    }
}
