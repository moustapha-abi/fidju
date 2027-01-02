package sn.fidju;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Matrice des refus (story L1-SEC-01, partie 1) : la matrice {@code security/access-matrix.yaml} est comparée au contrat
 * {@code docs/api/openapi.yaml}, aux routes enregistrées par Spring MVC et aux rôles déclarés par {@code @PreAuthorize},
 * puis chaque route servie est appelée sans jeton et avec chaque rôle refusé. Une route ajoutée au contrat ou au cœur
 * sans ligne dans la matrice fait échouer le test. Comptes et identifiants fictifs, base jetable.
 *
 * <p>Les contrôles de propriété (données d'autrui) sont la partie 2 : la matrice ne fait que nommer les tests existants.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.pricing.estimate-validity=10m",
    "fidju.anonymous-access.landmarks.per-ip-limit=100000",
    "fidju.anonymous-access.landmarks.per-ip-window=1h",
    "fidju.anonymous-access.landmarks.global-limit=100000",
    "fidju.anonymous-access.landmarks.global-window=1h",
    "fidju.anonymous-access.price-estimate.per-ip-limit=100000",
    "fidju.anonymous-access.price-estimate.per-ip-window=1h",
    "fidju.anonymous-access.price-estimate.global-limit=100000",
    "fidju.anonymous-access.price-estimate.global-window=1h",
    "fidju.anonymous-access.shared-ride.per-ip-limit=100000",
    "fidju.anonymous-access.shared-ride.per-ip-window=1h"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class AccessMatrixTests {

    private static final String MATRIX = "/security/access-matrix.yaml";
    // Les tests tournent depuis backend/ (répertoire de travail de Maven Surefire).
    private static final Path CONTRACT = Path.of("..", "docs", "api", "openapi.yaml");
    private static final Set<String> HTTP_METHODS = Set.of("get", "put", "post", "delete", "patch");
    /** Contrôleur qui n'existe que dans les tests : hors contrat. */
    private static final String TEST_CONTROLLER = "sn.fidju.account.security.SecuredTestController";

    private static final Pattern QUOTED_ROLE = Pattern.compile("'([A-Z_]+)'");
    private static final Pattern PATH_VARIABLE = Pattern.compile("\\{[^}]+}");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationContext context;

    @BeforeEach
    void registerTheRoleTablet() {
        TestTablets.ensureRoleTablet(jdbc);
    }

    // ---------------------------------------------------------------- la matrice face au contrat

    @Test
    void everyContractOperationHasExactlyOneRow() throws IOException {
        List<String> rows = matrix().rows().stream().map(Row::route).toList();

        assertThat(rows).doesNotHaveDuplicates();
        assertThat(rows)
                .as("Une ligne par opération du contrat (voir l'en-tête de access-matrix.yaml)")
                .containsExactlyInAnyOrderElementsOf(contract().keySet());
    }

    @Test
    void rolesAndAnonymousAccessMatchTheContract() throws IOException {
        Matrix matrix = matrix();
        Map<String, Map<String, Object>> contract = contract();
        List<String> violations = new ArrayList<>();
        for (Row row : matrix.rows()) {
            Map<String, Object> operation = contract.get(row.route());
            if (operation == null) {
                continue; // signalé par everyContractOperationHasExactlyOneRow
            }
            if (!new TreeSet<>(row.allowed()).equals(new TreeSet<>(strings(operation.get("x-roles"))))) {
                violations.add(row.route() + " : allowed diffère des x-roles");
            }
            List<String> both = new ArrayList<>(row.allowed());
            both.addAll(row.refused());
            if (both.size() != matrix.roles().size() || !new TreeSet<>(both).equals(new TreeSet<>(matrix.roles()))) {
                violations.add(row.route() + " : allowed et refused ne se partagent pas les rôles");
            }
            if (!row.anonymous().equals(anonymousOf(operation))) {
                violations.add(row.route() + " : anonymous devrait valoir " + anonymousOf(operation));
            }
            if (!row.anonymous().equals("401") && row.reference() == null) {
                violations.add(row.route() + " : route ouverte sans jeton sans reference");
            }
            if (!row.allowed().containsAll(row.notYetAdmitted())
                    || (!row.notYetAdmitted().isEmpty() && row.gap() == null)) {
                violations.add(row.route() + " : not_yet_admitted doit être dans allowed, avec gap");
            }
        }
        assertThat(violations).isEmpty();
        assertThat(matrix.roles())
                .containsExactly("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");
    }

    @Test
    void ownershipRulesNameExistingTests() throws IOException, ClassNotFoundException {
        List<String> violations = new ArrayList<>();
        for (Row row : matrix().rows()) {
            for (String reference : row.ownershipTests()) {
                if (reference.equals("manquant")) {
                    continue;
                }
                String[] parts = reference.split("#");
                Class<?> type = Class.forName("sn.fidju." + parts[0]);
                if (Arrays.stream(type.getDeclaredMethods()).noneMatch(m -> m.getName().equals(parts[1]))) {
                    violations.add(row.route() + " : test introuvable " + reference);
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    // ---------------------------------------------------------------- la matrice face au cœur

    @Test
    void servedRoutesAreExactlyTheRowsMarkedServed() throws IOException {
        List<String> served =
                matrix().rows().stream().filter(Row::served).map(Row::route).toList();

        assertThat(registeredRoutes().keySet())
                .as("Route servie sans ligne (ou ligne encore served: false), ou ligne sans contrôleur")
                .containsExactlyInAnyOrderElementsOf(served);
    }

    @Test
    void declaredRolesMatchTheMatrix() throws IOException {
        Map<String, HandlerMethod> routes = registeredRoutes();
        List<String> violations = new ArrayList<>();
        for (Row row : matrix().rows()) {
            HandlerMethod handler = routes.get(row.route());
            if (handler == null) {
                continue;
            }
            Set<String> expected = new TreeSet<>(row.allowed());
            expected.removeAll(row.notYetAdmitted());
            Set<String> declared = declaredRoles(handler);
            if (!declared.equals(expected)) {
                violations.add(row.route() + " : @PreAuthorize " + declared + ", matrice " + expected);
            }
        }
        assertThat(violations).isEmpty();
    }

    // ---------------------------------------------------------------- les appels

    @Test
    void anonymousCallsAndRefusedRolesAreRefused() throws Exception {
        Matrix matrix = matrix();
        List<String> violations = new ArrayList<>();
        for (Row row : matrix.rows()) {
            if (!row.served()) {
                continue;
            }
            int anonymous = status(row.route(), null);
            List<Integer> expected = row.anonymous().equals("401") ? List.of(401) : row.anonymousStatus();
            if (!expected.contains(anonymous)) {
                violations.add(row.route() + " sans jeton : " + anonymous + " au lieu de " + expected);
            }
            for (String role : matrix.roles()) {
                if (row.allowed().contains(role) && !row.notYetAdmitted().contains(role)) {
                    continue;
                }
                int status = status(row.route(), role);
                if (status != 403) {
                    violations.add(row.route() + " avec " + role + " : " + status + " au lieu de 403");
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    /** Témoin : les jetons de test sont acceptés, les 403 ci-dessus viennent donc du rôle. */
    @Test
    void everyRoleTokenIsAcceptedSomewhere() throws Exception {
        for (String role : matrix().roles()) {
            String route = role.equals("TABLET")
                    ? "GET /api/v1/tracking/reporting-config"
                    : "GET /api/v1/zones";
            assertThat(status(route, role)).as(role + " sur " + route).isNotIn(401, 403);
        }
    }

    // ---------------------------------------------------------------- outils

    /** Statut d'un appel avec un jeton du rôle, ou sans jeton si {@code role} vaut {@code null}. */
    private int status(String route, String role) throws Exception {
        String[] parts = route.split(" ");
        HttpMethod method = HttpMethod.valueOf(parts[0]);
        String path = PATH_VARIABLE
                .matcher(parts[1])
                .replaceAll(match -> UUID.randomUUID().toString());
        MockHttpServletRequestBuilder builder =
                request(method, path).header("Idempotency-Key", UUID.randomUUID().toString());
        // Corps vide mais lisible : sans règle de filtre, le corps est lu avant @PreAuthorize.
        if (!method.equals(HttpMethod.GET)) {
            builder.contentType(MediaType.APPLICATION_JSON).content("{}");
        }
        if (role != null) {
            builder.header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer());
        }
        return mvc.perform(builder).andReturn().getResponse().getStatus();
    }

    private Map<String, HandlerMethod> registeredRoutes() {
        Map<String, HandlerMethod> routes = new LinkedHashMap<>();
        context.getBeansOfType(RequestMappingHandlerMapping.class).values().forEach(mapping -> mapping
                .getHandlerMethods()
                .forEach((info, handler) -> {
                    if (handler.getBeanType().getName().equals(TEST_CONTROLLER)) {
                        return;
                    }
                    for (String path : info.getPatternValues()) {
                        if (!path.startsWith("/api/")) {
                            continue;
                        }
                        // Sans méthode déclarée, la route répond à toutes : elle ne correspond à aucune ligne.
                        if (info.getMethodsCondition().getMethods().isEmpty()) {
                            routes.put("ANY " + path, handler);
                        }
                        info.getMethodsCondition()
                                .getMethods()
                                .forEach(method -> routes.put(method.name() + " " + path, handler));
                    }
                }));
        return routes;
    }

    private static Set<String> declaredRoles(HandlerMethod handler) {
        PreAuthorize annotation =
                AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), PreAuthorize.class);
        if (annotation == null) {
            annotation = AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), PreAuthorize.class);
        }
        Set<String> roles = new TreeSet<>();
        if (annotation != null) {
            Matcher matcher = QUOTED_ROLE.matcher(annotation.value());
            while (matcher.find()) {
                roles.add(matcher.group(1));
            }
        }
        return roles;
    }

    private static String anonymousOf(Map<String, Object> operation) {
        if (!(operation.get("security") instanceof List<?> security)) {
            return "401";
        }
        if (security.isEmpty()) {
            return "public";
        }
        if (security.stream().anyMatch(item -> ((Map<?, ?>) item).isEmpty())) {
            return "admitted";
        }
        boolean signature = security.stream()
                .flatMap(item -> ((Map<?, ?>) item).keySet().stream())
                .anyMatch(key -> key.toString().toLowerCase(Locale.ROOT).endsWith("signature"));
        return signature ? "public" : "401";
    }

    /** Opérations du contrat, par clé « MÉTHODE /chemin ». */
    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> contract() throws IOException {
        Map<String, Object> document;
        try (InputStream in = Files.newInputStream(CONTRACT)) {
            document = new Yaml().load(in);
        }
        Map<String, Map<String, Object>> operations = new LinkedHashMap<>();
        ((Map<String, Map<String, Object>>) document.get("paths"))
                .forEach((path, item) -> item.forEach((method, operation) -> {
                    if (HTTP_METHODS.contains(method)) {
                        operations.put(
                                method.toUpperCase(Locale.ROOT) + " " + path, (Map<String, Object>) operation);
                    }
                }));
        assertThat(operations).isNotEmpty();
        return operations;
    }

    @SuppressWarnings("unchecked")
    private static Matrix matrix() throws IOException {
        Map<String, Object> document;
        try (InputStream in = AccessMatrixTests.class.getResourceAsStream(MATRIX)) {
            document = new Yaml().load(in);
        }
        List<Row> rows = new ArrayList<>();
        for (Map<String, Object> row : (List<Map<String, Object>>) document.get("routes")) {
            List<String> ownershipTests = new ArrayList<>();
            if (row.get("ownership") != null) {
                for (Map<String, Object> rule : (List<Map<String, Object>>) row.get("ownership")) {
                    ownershipTests.addAll(strings(rule.get("tests")));
                }
            }
            List<Integer> anonymousStatus = row.get("anonymous_status") == null
                    ? List.of()
                    : (List<Integer>) row.get("anonymous_status");
            rows.add(new Row(
                    (String) row.get("route"),
                    !Boolean.FALSE.equals(row.get("served")),
                    strings(row.get("allowed")),
                    strings(row.get("refused")),
                    String.valueOf(row.get("anonymous")),
                    anonymousStatus,
                    (String) row.get("reference"),
                    strings(row.get("not_yet_admitted")),
                    (String) row.get("gap"),
                    ownershipTests));
        }
        return new Matrix(strings(document.get("roles")), rows);
    }

    private static List<String> strings(Object value) {
        return value == null
                ? List.of()
                : ((List<?>) value).stream().map(String::valueOf).toList();
    }

    private record Matrix(List<String> roles, List<Row> rows) {}

    private record Row(
            String route,
            boolean served,
            List<String> allowed,
            List<String> refused,
            String anonymous,
            List<Integer> anonymousStatus,
            String reference,
            List<String> notYetAdmitted,
            String gap,
            List<String> ownershipTests) {}
}
