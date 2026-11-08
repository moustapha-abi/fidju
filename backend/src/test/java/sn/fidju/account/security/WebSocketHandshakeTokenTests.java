package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;

/**
 * La poignée de main de {@code /ws} n'est jamais authentifiée par l'en-tête {@code Authorization} : seule la trame
 * STOMP {@code CONNECT} authentifie une session ({@code docs/api/websocket.md}, section 1). Les routes REST lisent le
 * jeton comme avant.
 */
class WebSocketHandshakeTokenTests {

    private final BearerTokenResolver resolver = SecurityConfiguration.bearerTokenResolverIgnoringWebSocketHandshake();

    @ParameterizedTest
    @ValueSource(strings = {"/ws", "/ws/"})
    void theHandshakeTokenIsIgnored(String path) {
        assertThat(resolver.resolve(request("", path))).isNull();
        assertThat(resolver.resolve(request("/coeur", "/coeur" + path))).isNull();
    }

    @Test
    void theRestRoutesStillReadTheToken() {
        assertThat(resolver.resolve(request("", "/api/v1/rides"))).isEqualTo("jeton-fictif");
        assertThat(resolver.resolve(request("", "/wsx"))).isEqualTo("jeton-fictif");
    }

    private static MockHttpServletRequest request(String contextPath, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setContextPath(contextPath);
        request.addHeader("Authorization", "Bearer jeton-fictif");
        return request;
    }
}
