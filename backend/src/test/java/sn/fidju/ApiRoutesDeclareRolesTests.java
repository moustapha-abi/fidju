package sn.fidju;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Toute route de l'API déclare ses rôles (C40). La règle générale de {@code /api/**} ouvre une route aux sept rôles du
 * contrat ; sans {@code @PreAuthorize} sur sa méthode ou sur sa classe, une route serait donc ouverte à tous, ce qui
 * n'est jamais voulu. Ce test parcourt les routes réellement enregistrées par Spring MVC et échoue sur la première
 * méthode de contrôleur dont un chemin commence par {@code /api/} et qui n'a pas d'annotation.
 *
 * <p>La correspondance avec les {@code x-roles} de {@code docs/api/openapi.yaml} n'est pas vérifiée ici.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class ApiRoutesDeclareRolesTests {

    /**
     * Routes publiques du contrat ({@code x-roles: []}), dispensées de {@code @PreAuthorize} : {@code requestOtp}
     * (ouverte sans jeton, sous la limite par adresse de {@code OtpRequestAccessFilter}) et {@code verifyOtp} (ouverte
     * sans jeton, sous sa propre limite par adresse, {@code PassengerLoginAccessFilter} ; fermée sans clé de signature du
     * ticket ou sans cette limite) ; {@code receiveWaveWebhook} (sans jeton, signature du corps vérifiée).
     *
     * <p>Une entrée est un motif de chemin tel que Spring MVC l'enregistre (par exemple {@code /api/v1/tarifs}). En
     * ajouter une suppose : l'opération correspondante porte {@code x-roles: []} dans le contrat, la route est ouverte
     * explicitement dans {@code SecurityConfiguration} (sinon la règle de {@code /api/**} la ferme quand même), et la
     * pull request porte le label {@code validation-humaine}.
     */
    static final Set<String> PUBLIC_API_ROUTES =
            Set.of(
                    "/api/v1/auth/otp/requests",
                    "/api/v1/auth/otp/verifications",
                    "/api/v1/payments/webhooks/wave",
                    "/api/v1/shared-rides/{shareToken}");

    private static final String API_PREFIX = "/api/";

    @Autowired
    private ApplicationContext context;

    @Test
    void everyApiRouteDeclaresItsRoles() {
        List<String> apiRoutes = new ArrayList<>();
        List<String> violations = new ArrayList<>();
        context.getBeansOfType(RequestMappingHandlerMapping.class).values().forEach(mapping -> {
            Map<RequestMappingInfo, HandlerMethod> methods = mapping.getHandlerMethods();
            apiRoutes.addAll(apiPaths(methods));
            violations.addAll(violations(methods, PUBLIC_API_ROUTES));
        });

        // Garde-fou : le parcours voit bien des routes de l'API (au moins celles du contrôleur de test).
        assertThat(apiRoutes).isNotEmpty();
        assertThat(violations)
                .as("Routes de l'API sans @PreAuthorize : reprendre les x-roles du contrat (backend/README.md,"
                        + " « Déclarer les rôles d'une route »)")
                .isEmpty();
    }

    @Test
    void publicRoutesListIsTheOtpRoutesTheWaveWebhookAndTheSharedRideOnly() {
        assertThat(PUBLIC_API_ROUTES)
                .containsExactlyInAnyOrder(
                        "/api/v1/auth/otp/requests",
                        "/api/v1/auth/otp/verifications",
                        "/api/v1/payments/webhooks/wave",
                        "/api/v1/shared-rides/{shareToken}");
    }

    // ---------------------------------------------------------------- la règle elle-même, sans contexte Spring

    @Test
    void routeWithoutAnnotationIsReported() throws NoSuchMethodException {
        Map<RequestMappingInfo, HandlerMethod> methods = Map.of(
                RequestMappingInfo.paths("/api/v1/ouverte").build(),
                handler(new Unannotated(), "open"));

        List<String> violations = violations(methods, Set.of());
        assertThat(violations).hasSize(1);
        assertThat(violations.get(0)).contains("/api/v1/ouverte", "Unannotated#open");
    }

    @Test
    void annotationOnMethodOrClassIsEnough() throws NoSuchMethodException {
        Map<RequestMappingInfo, HandlerMethod> methods = Map.of(
                RequestMappingInfo.paths("/api/v1/methode").build(), handler(new Unannotated(), "secured"),
                RequestMappingInfo.paths("/api/v1/classe").build(), handler(new AnnotatedClass(), "open"));

        assertThat(violations(methods, Set.of())).isEmpty();
    }

    @Test
    void routesOutsideApiAndPublicRoutesAreNotReported() throws NoSuchMethodException {
        Map<RequestMappingInfo, HandlerMethod> methods = Map.of(
                RequestMappingInfo.paths("/autre").build(), handler(new Unannotated(), "open"),
                RequestMappingInfo.paths("/api/v1/publique").build(), handler(new Unannotated(), "other"));

        assertThat(violations(methods, Set.of("/api/v1/publique"))).isEmpty();
    }

    @Test
    void oneApiPathAmongSeveralIsEnoughToRequireAnnotation() throws NoSuchMethodException {
        Map<RequestMappingInfo, HandlerMethod> methods = Map.of(
                RequestMappingInfo.paths("/autre", "/api/v1/double").build(), handler(new Unannotated(), "open"));

        assertThat(violations(methods, Set.of())).hasSize(1);
    }

    // ---------------------------------------------------------------- outils

    /** Méthodes de contrôleur qui ont un chemin sous {@code /api/}, hors liste publique, et pas de {@code @PreAuthorize}. */
    static List<String> violations(Map<RequestMappingInfo, HandlerMethod> methods, Set<String> publicRoutes) {
        List<String> violations = new ArrayList<>();
        methods.forEach((info, handler) -> {
            boolean protectedApiPath = info.getPatternValues().stream()
                    .anyMatch(path -> path.startsWith(API_PREFIX) && !publicRoutes.contains(path));
            if (protectedApiPath && !declaresRoles(handler)) {
                violations.add(new TreeSet<>(info.getPatternValues()) + " → "
                        + handler.getBeanType().getName() + "#" + handler.getMethod().getName());
            }
        });
        return violations;
    }

    private static List<String> apiPaths(Map<RequestMappingInfo, HandlerMethod> methods) {
        return methods.keySet().stream()
                .flatMap(info -> info.getPatternValues().stream())
                .filter(path -> path.startsWith(API_PREFIX))
                .toList();
    }

    private static boolean declaresRoles(HandlerMethod handler) {
        return AnnotatedElementUtils.hasAnnotation(handler.getMethod(), PreAuthorize.class)
                || AnnotatedElementUtils.hasAnnotation(handler.getBeanType(), PreAuthorize.class);
    }

    private static HandlerMethod handler(Object bean, String methodName) throws NoSuchMethodException {
        Method method = bean.getClass().getMethod(methodName);
        return new HandlerMethod(bean, method);
    }

    /** Pas un contrôleur Spring : n'est jamais enregistré, sert seulement à éprouver la règle. */
    static class Unannotated {

        @GetMapping
        public String open() {
            return "";
        }

        @GetMapping
        public String other() {
            return "";
        }

        @GetMapping
        @PreAuthorize("hasRole('ADMIN')")
        public String secured() {
            return "";
        }
    }

    /** Pas un contrôleur Spring : annotation portée par la classe. */
    @PreAuthorize("hasRole('ADMIN')")
    static class AnnotatedClass {

        @GetMapping
        public String open() {
            return "";
        }
    }
}
