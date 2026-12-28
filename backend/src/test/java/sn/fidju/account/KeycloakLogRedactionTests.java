package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import sn.fidju.FidjuApplication;
import sn.fidju.TestDatabase;

/**
 * Aucun numéro de téléphone dans les journaux du cœur, même au niveau {@code DEBUG}, quand un compte est cherché ou créé
 * dans Keycloak (L1-ACC-01, issue #653) : le nom d'utilisateur d'un compte du personnel sans matricule est son numéro, et
 * il voyage dans l'adresse de la recherche et dans le corps de la création. Un passager n'envoie plus son numéro (nom
 * d'utilisateur opaque, ADR 0086) : {@link PassengerKeycloakRequestsTests}. Ce contrôle reste la protection du numéro d'un
 * compte du personnel, et de tout nom d'utilisateur.
 *
 * <p>Le cœur démarre comme en recette (configuration des fichiers, racine des journaux à {@code DEBUG}) avec le vrai
 * client {@link KeycloakHttpAdmin}, face à un serveur HTTP local qui joue Keycloak. Avant le correctif, le client HTTP du
 * JDK écrivait la ligne de requête avec l'adresse complète à {@code FINE} (donc à {@code DEBUG}), numéro compris. Trois
 * appels : une recherche, une création, une recherche sans réponse (connexion coupée), dont l'exception, avec toute sa
 * chaîne de causes, est écrite comme le ferait le conteneur pour une exception non traitée.
 *
 * <p>Le serveur de test journalise lui-même ce qu'il reçoit ({@code com.sun.net.httpserver}) : ses lignes sont écartées
 * de la vérification, qui ne porte que sur le code du cœur et ses bibliothèques.
 *
 * <p><strong>Données de test fictives</strong> : numéros inventés.
 */
@ExtendWith(OutputCaptureExtension.class)
class KeycloakLogRedactionTests {

    private static final String SEARCHED = "+221770001501";
    private static final String CREATED = "+221770001502";
    private static final String UNREACHABLE = "+221770001503";
    /** Les trois numéros sans le « + » : ils se retrouvent aussi bien en clair que sous la forme {@code %2B…}. */
    private static final String[] DIGITS = {"221770001501", "221770001502", "221770001503"};

    @Test
    void noPhoneNumberIsLoggedAtDebugWhenAnAccountIsSearchedOrCreated(CapturedOutput output) throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer keycloak = fakeKeycloak(requests);
        try (ConfigurableApplicationContext context = run(keycloak)) {
            KeycloakAdmin admin = context.getBean(KeycloakAdmin.class);
            assertThat(admin).isInstanceOf(KeycloakHttpAdmin.class);

            assertThat(admin.findUserByUsername(SEARCHED)).isEmpty();
            UUID created = admin.createUser(new KeycloakAdmin.NewKeycloakUser(CREATED, null, null, null));
            Throwable failure = catchThrowable(() -> admin.findUserByUsername(UNREACHABLE));

            assertThat(created).isNotNull();
            assertThat(failure).isInstanceOf(KeycloakAdminException.class);
            // Le conteneur écrit une exception non traitée avec toute sa chaîne de causes.
            LoggerFactory.getLogger("test.unhandled").error("Servlet.service() a levé une exception", failure);
            assertThat(failureText(failure)).doesNotContain(DIGITS);
        } finally {
            keycloak.stop(0);
        }

        // Le test porte bien sur du DEBUG, et les trois appels sont partis (jeton, recherche, création, recherche coupée).
        assertThat(requests.get()).isGreaterThanOrEqualTo(4);
        assertThat(output.getAll()).contains(" DEBUG ");
        String logs = output.getAll().lines()
                .filter(line -> !line.contains("com.sun.net.httpserver"))
                .collect(Collectors.joining("\n"));
        assertThat(logs).doesNotContain(DIGITS);
    }

    /** Message, trace et causes de l'exception, avec le message de chacune. */
    private static String failureText(Throwable failure) {
        StringWriter text = new StringWriter();
        failure.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    /** Keycloak simulé : jeton, recherche vide, création ; la recherche du dernier numéro coupe la connexion. */
    private static HttpServer fakeKeycloak(AtomicInteger requests) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getRawQuery();
            if (path.endsWith("/protocol/openid-connect/token")) {
                json(exchange, 200, "{\"access_token\":\"jeton-de-test\",\"expires_in\":300}");
            } else if (exchange.getRequestMethod().equals("POST") && path.endsWith("/users")) {
                exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + server.getAddress().getPort()
                        + "/auth/admin/realms/fidju/users/" + UUID.randomUUID());
                exchange.sendResponseHeaders(201, -1);
                exchange.close();
            } else if (query != null && query.contains("221770001503")) {
                // Aucune réponse : la connexion est coupée.
                exchange.close();
            } else {
                json(exchange, 200, "[]");
            }
        });
        server.start();
        return server;
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    /** Cœur démarré avec le vrai client Keycloak, racine des journaux à DEBUG ; base de test. */
    private static ConfigurableApplicationContext run(HttpServer keycloak) {
        List<String> arguments = new ArrayList<>();
        arguments.add("--server.port=0");
        arguments.addAll(List.of(TestDatabase.commandLineArguments()));
        arguments.add("--logging.level.root=DEBUG");
        arguments.add("--fidju.account.keycloak-admin.provider=keycloak");
        arguments.add("--fidju.account.keycloak-admin.server-url=http://127.0.0.1:" + keycloak.getAddress().getPort()
                + "/auth");
        arguments.add("--fidju.account.keycloak-admin.client-secret=secret-de-test-a-ne-jamais-journaliser");
        return new SpringApplicationBuilder(FidjuApplication.class).run(arguments.toArray(String[]::new));
    }
}
