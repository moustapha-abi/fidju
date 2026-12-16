package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.fidju.FidjuApplication;
import sn.fidju.TestDatabase;
import sn.fidju.shared.PhoneNumber;

/**
 * Ce que le cœur envoie réellement à Keycloak pour un passager (L1-ACC-01, partie 3, ADR 0086), de bout en bout : le
 * vrai {@link PassengerAccounts}, le vrai journal d'audit, la vraie base et le vrai client {@link KeycloakHttpAdmin}, face
 * à un serveur HTTP local qui joue Keycloak <b>avec un état</b> (comptes, rôles du royaume, conflit {@code 409}) et garde
 * chaque requête reçue (méthode, adresse complète avec son texte de requête, corps).
 *
 * <p>Le numéro n'apparaît dans aucune requête, ni dans l'adresse ni dans le corps, sous aucune forme ({@code +221…},
 * {@code %2B221…}, chiffres seuls). Le seul nom d'utilisateur envoyé est le nom opaque retenu, un UUID v4. Même résultat
 * quand la réponse de création est perdue (connexion coupée après le traitement) : un seul compte dans Keycloak, repris
 * par le même nom.
 *
 * <p>Le journal du cœur, racine à {@code DEBUG}, ne contient ni le numéro ni le nom opaque (première connexion).
 *
 * <p><strong>Données de test fictives</strong> : numéros inventés, de la forme {@code +2217700017xx}.
 */
@ExtendWith(OutputCaptureExtension.class)
class PassengerKeycloakRequestsTests {

    private static final String PHONE = "+221770001701";
    private static final String LOST_RESPONSE_PHONE = "+221770001702";
    private static final String NO_OFFLINE_PHONE = "+221770001703";
    /** Le numéro sous toutes ses formes : complet, sans le « + », et sans l'indicatif. */
    private static final String[] DIGITS = {"221770001701", "221770001702", "221770001703", "770001701", "770001702",
        "770001703"};

    private static final Pattern USERNAME_IN_BODY = Pattern.compile("\"username\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern NAME_IN_ROLE = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern UUID_V4 =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    /** Keycloak simulé, avec état. */
    private static final class FakeKeycloak {

        private final Map<String, UUID> idsByUsername = new LinkedHashMap<>();
        private final Map<UUID, Set<String>> rolesById = new LinkedHashMap<>();
        private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
        private final Set<String> realmRoles = new LinkedHashSet<>(List.of("PASSENGER", "DRIVER", "offline_access"));
        private final AtomicBoolean dropNextCreationResponse = new AtomicBoolean();
        private final HttpServer server;

        FakeKeycloak() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        int port() {
            return server.getAddress().getPort();
        }

        void stop() {
            server.stop(0);
        }

        List<String> requests() {
            synchronized (requests) {
                return List.copyOf(requests);
            }
        }

        synchronized void realmWithoutOfflineAccess() {
            realmRoles.remove("offline_access");
        }

        synchronized void restoreOfflineAccess() {
            realmRoles.add("offline_access");
        }

        void dropNextCreationResponse() {
            dropNextCreationResponse.set(true);
        }

        synchronized Set<String> usernames() {
            return Set.copyOf(idsByUsername.keySet());
        }

        synchronized Set<String> rolesOfUsername(String username) {
            return Set.copyOf(rolesById.get(idsByUsername.get(username)));
        }

        private synchronized void handle(HttpExchange exchange) throws IOException {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getRawPath();
            String query = exchange.getRequestURI().getRawQuery();
            String target = path + (query == null ? "" : "?" + query);
            // Les requêtes d'administration seulement : le point de jeton ne porte que le secret du compte de service.
            if (!path.endsWith("/protocol/openid-connect/token")) {
                requests.add(method + " " + target + " " + body);
            }
            if (path.endsWith("/protocol/openid-connect/token")) {
                json(exchange, 200, "{\"access_token\":\"jeton-de-test\",\"expires_in\":300}");
            } else if (method.equals("GET") && path.endsWith("/users")) {
                String username = decode(query, "username");
                UUID id = idsByUsername.get(username);
                json(exchange, 200, id == null
                        ? "[]"
                        : "[{\"id\":\"" + id + "\",\"username\":\"" + username + "\",\"enabled\":true}]");
            } else if (method.equals("POST") && path.endsWith("/users")) {
                create(exchange, body);
            } else if (path.endsWith("/role-mappings/realm/composite") || (method.equals("GET")
                    && path.endsWith("/role-mappings/realm"))) {
                json(exchange, 200, roleList(rolesById.get(userId(path))));
            } else if (path.endsWith("/role-mappings/realm/available")) {
                Set<String> available = new LinkedHashSet<>(realmRoles);
                available.removeAll(rolesById.get(userId(path)));
                json(exchange, 200, roleList(available));
            } else if (method.equals("POST") && path.endsWith("/role-mappings/realm")) {
                Matcher names = NAME_IN_ROLE.matcher(body);
                while (names.find()) {
                    rolesById.get(userId(path)).add(names.group(1));
                }
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            } else {
                json(exchange, 404, "{}");
            }
        }

        private void create(HttpExchange exchange, String body) throws IOException {
            Matcher username = USERNAME_IN_BODY.matcher(body);
            String name = username.find() ? username.group(1) : "";
            if (idsByUsername.containsKey(name)) {
                json(exchange, 409, "{\"errorMessage\":\"User exists with same username\"}");
                return;
            }
            UUID id = UUID.randomUUID();
            idsByUsername.put(name, id);
            rolesById.put(id, new LinkedHashSet<>());
            if (dropNextCreationResponse.compareAndSet(true, false)) {
                // Le compte est créé, mais la réponse est perdue : la connexion est coupée.
                exchange.close();
                return;
            }
            exchange.getResponseHeaders().add("Location",
                    "http://127.0.0.1:" + port() + "/auth/admin/realms/fidju/users/" + id);
            exchange.sendResponseHeaders(201, -1);
            exchange.close();
        }

        private UUID userId(String path) {
            Matcher id = Pattern.compile("/users/([0-9a-f-]{36})/").matcher(path);
            if (!id.find()) {
                throw new IllegalStateException("adresse sans identifiant de compte");
            }
            return UUID.fromString(id.group(1));
        }

        private static String roleList(Set<String> names) {
            return names.stream()
                    .map(name -> "{\"id\":\"r-" + name + "\",\"name\":\"" + name + "\"}")
                    .collect(Collectors.joining(",", "[", "]"));
        }

        private static String decode(String rawQuery, String key) {
            for (String pair : rawQuery.split("&")) {
                if (pair.startsWith(key + "=")) {
                    return URLDecoder.decode(pair.substring(key.length() + 1), StandardCharsets.UTF_8);
                }
            }
            return "";
        }

        private static void json(HttpExchange exchange, int status, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        }
    }

    /** Première connexion : recherche, création, attribution des deux rôles, ligne locale ; aucun numéro dans aucune requête. */
    @Test
    void aFirstLoginSendsAnOpaqueUsernameAndBothRolesAndNeverTheNumber(CapturedOutput output) throws Exception {
        FakeKeycloak keycloak = new FakeKeycloak();
        try (ConfigurableApplicationContext context = run(keycloak)) {
            // Base partagée par toute la JVM : nettoyée une fois les tables créées par le démarrage du cœur.
            clean(PHONE);
            PassengerAccounts accounts = context.getBean(PassengerAccounts.class);

            PassengerAccounts.Account account = accounts.findOrCreate(PhoneNumber.of(PHONE));

            assertThat(account.created()).isTrue();
            List<String> requests = keycloak.requests();
            assertNoNumber(requests);
            // Un seul nom d'utilisateur, opaque, présent dans la recherche et dans le corps de la création.
            assertThat(keycloak.usernames()).hasSize(1).allSatisfy(name -> assertThat(name).matches(UUID_V4));
            String username = keycloak.usernames().iterator().next();
            assertThat(requests).filteredOn(request -> request.startsWith("GET ") && request.contains("/users?"))
                    .singleElement()
                    .satisfies(search -> assertThat(search).contains("exact=true&username=" + username));
            assertThat(requests).filteredOn(request -> request.startsWith("POST ") && request.contains("/users "))
                    .singleElement()
                    .satisfies(create -> assertThat(create)
                            .contains("\"username\":\"" + username + "\"")
                            .doesNotContain("firstName", "lastName", "email", "password", "credentials"));
            // Les deux rôles en une seule requête d'écriture, qui ne porte aucun autre rôle.
            assertThat(requests).filteredOn(request -> request.startsWith("POST ")
                            && request.contains("/role-mappings/realm "))
                    .singleElement()
                    .satisfies(assign -> assertThat(assign)
                            .contains("\"name\":\"PASSENGER\"", "\"name\":\"offline_access\"")
                            .doesNotContain("DRIVER", "OPERATOR", "ADMIN", "TABLET"));
            assertThat(keycloak.rolesOfUsername(username)).containsExactlyInAnyOrder("PASSENGER", "offline_access");
            // Journal d'audit complet : recherche, création, attribution.
            assertThat(auditActions()).containsExactlyInAnyOrder("FIND_USER", "CREATE_USER", "ASSIGN_REALM_ROLES");
            assertThat(reservations(PHONE)).isZero();
            assertThat(localRows(PHONE)).isEqualTo(1);

            // Connexion suivante : passager connu, aucune requête de plus.
            int before = requests.size();
            assertThat(accounts.findOrCreate(PhoneNumber.of(PHONE)).created()).isFalse();
            assertThat(keycloak.requests()).hasSize(before);

            // Journal du cœur à DEBUG : ni le numéro ni le nom opaque (le serveur simulé écrit ses propres lignes).
            assertThat(output.getAll()).contains(" DEBUG ");
            String logs = output.getAll().lines()
                    .filter(line -> !line.contains("com.sun.net.httpserver"))
                    .collect(Collectors.joining("\n"));
            assertThat(logs).doesNotContain(DIGITS).doesNotContain(username);
        } finally {
            keycloak.stop();
            clean(PHONE);
        }
    }

    /** Réponse de création perdue : le compte existe, la reprise le trouve par le même nom opaque ; un seul compte. */
    @Test
    void aLostCreationResponseIsResumedByTheSameOpaqueNameWithOneAccount() throws Exception {
        FakeKeycloak keycloak = new FakeKeycloak();
        keycloak.dropNextCreationResponse();
        try (ConfigurableApplicationContext context = run(keycloak)) {
            // Base partagée par toute la JVM : nettoyée une fois les tables créées par le démarrage du cœur.
            clean(LOST_RESPONSE_PHONE);
            PassengerAccounts accounts = context.getBean(PassengerAccounts.class);

            PassengerAccounts.Account account = accounts.findOrCreate(PhoneNumber.of(LOST_RESPONSE_PHONE));

            assertThat(account.created()).isTrue();
            assertNoNumber(keycloak.requests());
            // Un seul compte, même si le client a renvoyé la création (le renvoi reçoit 409 : même nom, même compte).
            assertThat(keycloak.usernames()).hasSize(1);
            assertThat(keycloak.rolesOfUsername(keycloak.usernames().iterator().next()))
                    .containsExactlyInAnyOrder("PASSENGER", "offline_access");
            assertThat(localRows(LOST_RESPONSE_PHONE)).isEqualTo(1);
            assertThat(reservations(LOST_RESPONSE_PHONE)).isZero();
        } finally {
            keycloak.stop();
            clean(LOST_RESPONSE_PHONE);
        }
    }

    /**
     * Rôle {@code offline_access} absent du royaume : la connexion échoue (aucune ligne locale, aucun rôle écrit) ; la
     * reprise, une fois le rôle présent, trouve le même compte, sans nouvelle création.
     */
    @Test
    void aRealmWithoutOfflineAccessWritesNoRoleAndTheLoginIsResumedOnceFixed() throws Exception {
        FakeKeycloak keycloak = new FakeKeycloak();
        keycloak.realmWithoutOfflineAccess();
        try (ConfigurableApplicationContext context = run(keycloak)) {
            // Base partagée par toute la JVM : nettoyée une fois les tables créées par le démarrage du cœur.
            clean(NO_OFFLINE_PHONE);
            PassengerAccounts accounts = context.getBean(PassengerAccounts.class);

            assertThatThrownBy(() -> accounts.findOrCreate(PhoneNumber.of(NO_OFFLINE_PHONE)))
                    .isInstanceOf(KeycloakAdminException.class)
                    .hasMessageContaining("offline_access");

            String username = keycloak.usernames().iterator().next();
            assertThat(keycloak.rolesOfUsername(username)).isEmpty();
            assertThat(keycloak.requests()).noneMatch(request -> request.startsWith("POST ")
                    && request.contains("/role-mappings/realm "));
            assertThat(localRows(NO_OFFLINE_PHONE)).isZero();
            assertThat(reservations(NO_OFFLINE_PHONE)).isEqualTo(1);

            keycloak.restoreOfflineAccess();
            PassengerAccounts.Account resumed = accounts.findOrCreate(PhoneNumber.of(NO_OFFLINE_PHONE));

            assertThat(resumed.created()).isTrue();
            assertThat(keycloak.usernames()).containsExactly(username);
            assertThat(keycloak.rolesOfUsername(username)).containsExactlyInAnyOrder("PASSENGER", "offline_access");
            assertNoNumber(keycloak.requests());
            assertThat(reservations(NO_OFFLINE_PHONE)).isZero();
        } finally {
            keycloak.stop();
            clean(NO_OFFLINE_PHONE);
        }
    }

    private static void assertNoNumber(List<String> requests) {
        assertThat(requests).isNotEmpty();
        for (String request : requests) {
            assertThat(request).doesNotContain(DIGITS).doesNotContain("%2B221").doesNotContain("+221");
        }
    }

    private static List<String> auditActions() {
        return TestDatabase.owner().queryForList(
                "SELECT action FROM fidju.keycloak_admin_calls WHERE actor_id = ? AND outcome = 'SUCCEEDED'",
                String.class,
                PassengerAccounts.LOGIN_ACTOR);
    }

    private static long reservations(String phone) {
        return TestDatabase.owner().queryForObject(
                "SELECT count(*) FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?", Long.class, phone);
    }

    private static long localRows(String phone) {
        return TestDatabase.owner().queryForObject(
                "SELECT count(*) FROM fidju.users WHERE phone_number = ?", Long.class, phone);
    }

    private static void clean(String phone) {
        JdbcTemplate owner = TestDatabase.owner();
        owner.update("DELETE FROM fidju.users WHERE phone_number = ?", phone);
        owner.update("DELETE FROM fidju.passenger_keycloak_usernames WHERE phone_number = ?", phone);
        owner.update("DELETE FROM fidju.keycloak_admin_calls WHERE actor_id = ?", PassengerAccounts.LOGIN_ACTOR);
    }

    /** Cœur démarré avec le vrai client Keycloak, face au Keycloak simulé ; base de test. */
    private static ConfigurableApplicationContext run(FakeKeycloak keycloak) {
        List<String> arguments = new ArrayList<>();
        arguments.add("--server.port=0");
        arguments.add("--logging.level.root=DEBUG");
        arguments.addAll(List.of(TestDatabase.commandLineArguments()));
        arguments.add("--fidju.account.keycloak-admin.provider=keycloak");
        arguments.add("--fidju.account.keycloak-admin.server-url=http://127.0.0.1:" + keycloak.port() + "/auth");
        arguments.add("--fidju.account.keycloak-admin.client-secret=secret-de-test-a-ne-jamais-journaliser");
        return new SpringApplicationBuilder(FidjuApplication.class).run(arguments.toArray(String[]::new));
    }
}
