package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Origine de la poignée de main {@code /ws} derrière le frontal HTTPS de la recette (revue Codex de la PR #241) : profil
 * {@code recette} réel ({@code server.forward-headers-strategy: native}), vrai serveur Tomcat sur un port aléatoire.
 *
 * <p>Le client se connecte depuis la boucle locale, adresse de proxy interne pour Tomcat, comme Caddy depuis le réseau
 * Docker, et envoie les en-têtes que Caddy ajoute ({@code X-Forwarded-For}, {@code X-Forwarded-Proto},
 * {@code X-Forwarded-Host}) avec l'origine du navigateur. Seule la poignée de main est vérifiée : sans issuer, le
 * profil refuse tous les jetons, et aucune trame {@code CONNECT} n'est envoyée.
 *
 * <p><strong>Données de test fictives</strong> : domaines réservés {@code .example}, adresse de documentation
 * {@code 203.0.113.10} (RFC 5737).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "FIDJU_OIDC_ISSUER_URI=")
@ActiveProfiles("recette")
@Import(TestDatabaseConfiguration.class)
class RecetteForwardedOriginIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final String PUBLIC_HOST = "recette.fidju.example";

    @LocalServerPort
    private int port;

    @Test
    void theBackOfficeOriginIsAcceptedBehindTheHttpsFrontEnd() throws Exception {
        WebSocketSession session = handshake(forwarded("https://" + PUBLIC_HOST, "https"))
                .get(WAIT.toSeconds(), TimeUnit.SECONDS);
        try {
            assertThat(session.isOpen()).isTrue();
        } finally {
            session.close();
        }
    }

    @Test
    void aForeignOriginIsRefusedEvenBehindTheFrontEnd() {
        assertRefused(handshake(forwarded("https://autre.example", "https")));
    }

    /** Cas de la remarque : requête vue en HTTP (pas de {@code X-Forwarded-Proto}) pour une origine HTTPS. */
    @Test
    void theHttpsOriginIsRefusedWithoutTheForwardedProtocol() {
        assertRefused(handshake(forwarded("https://" + PUBLIC_HOST, null)));
    }

    /** Apps mobiles : pas d'en-tête {@code Origin}. */
    @Test
    void aHandshakeWithoutOriginIsAccepted() throws Exception {
        WebSocketSession session = handshake(new WebSocketHttpHeaders()).get(WAIT.toSeconds(), TimeUnit.SECONDS);
        try {
            assertThat(session.isOpen()).isTrue();
        } finally {
            session.close();
        }
    }

    private static WebSocketHttpHeaders forwarded(String origin, String protocol) {
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        headers.add(HttpHeaders.ORIGIN, origin);
        headers.add("X-Forwarded-For", "203.0.113.10");
        headers.add("X-Forwarded-Host", PUBLIC_HOST);
        if (protocol != null) {
            headers.add("X-Forwarded-Proto", protocol);
        }
        return headers;
    }

    private CompletableFuture<WebSocketSession> handshake(WebSocketHttpHeaders headers) {
        return new StandardWebSocketClient()
                .execute(new TextWebSocketHandler(), headers, URI.create("ws://localhost:" + port + "/ws"));
    }

    /** Poignée de main refusée par le contrôle d'origine de Spring : réponse {@code 403}, aucune session ouverte. */
    private static void assertRefused(CompletableFuture<WebSocketSession> handshake) {
        assertThatThrownBy(() -> handshake.get(WAIT.toSeconds(), TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasStackTraceContaining("403");
    }
}
