package sn.fidju.account.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.springframework.http.HttpMethod;

/**
 * Opérations du contrat ouvertes sans compte (ADR 0061, décision 3 ; contrat 3.9.0) : {@code createPriceEstimate} et
 * {@code listLandmarks}. Seul le chemin exact et la méthode du contrat sont concernés ; toute autre route, ou une
 * autre méthode sur ces chemins, reste refusée sans jeton (ADR 0063, décision 8).
 */
enum AnonymousOperation {
    PRICE_ESTIMATE("createPriceEstimate", HttpMethod.POST, "/api/v1/pricing/estimates"),
    LANDMARKS("listLandmarks", HttpMethod.GET, "/api/v1/places/landmarks");

    private final String operationId;
    private final HttpMethod method;
    private final String path;

    AnonymousOperation(String operationId, HttpMethod method, String path) {
        this.operationId = operationId;
        this.method = method;
        this.path = path;
    }

    String operationId() {
        return operationId;
    }

    HttpMethod method() {
        return method;
    }

    String path() {
        return path;
    }

    /** Opération ouverte sans compte que vise la requête, d'après sa méthode et son chemin exact. */
    static Optional<AnonymousOperation> of(HttpServletRequest request) {
        String requestPath = pathWithinApplication(request);
        for (AnonymousOperation operation : values()) {
            if (operation.method.matches(request.getMethod()) && operation.path.equals(requestPath)) {
                return Optional.of(operation);
            }
        }
        return Optional.empty();
    }

    private static String pathWithinApplication(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        return contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)
                ? uri.substring(contextPath.length())
                : uri;
    }
}
