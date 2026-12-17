package sn.fidju.account.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Limite par adresse IP de {@code verifyOtp} ({@code POST /api/v1/auth/otp/verifications}, route publique), avant tout
 * traitement : avant la lecture du corps et avant toute lecture en base. Chemin exact et méthode du contrat seulement.
 * Mêmes règles que {@link OtpRequestAccessFilter} : jeton valide présenté, {@code 403 FORBIDDEN} quel que soit le rôle
 * ({@code x-roles} est vide), avant le contrôle de route fermée ; route fermée ({@link PassengerLoginAccess#isOpen}) :
 * {@code 401 UNAUTHENTICATED} ; seuil dépassé : {@code 429 RATE_LIMITED} avec {@code Retry-After}. Un jeton présenté est
 * contrôlé avant ce filtre, comme sur toute route (invalide : {@code 401}).
 *
 * <p>Le compteur est celui de {@link PassengerLoginAccess}, sans lien avec celui de {@code requestOtp}. Les limites par
 * numéro (blocage après les essais erronés) et l'ordre des refus du code sont ceux du service du code SMS.
 */
final class PassengerLoginAccessFilter extends OncePerRequestFilter {

    /** Chemin de l'opération {@code verifyOtp} ; la règle d'autorisation l'ouvre sans jeton. */
    static final String PATH = "/api/v1/auth/otp/verifications";

    /**
     * Attribut de requête posé quand l'appel a passé ce filtre (jeton absent, route ouverte, limite respectée) ; exigé par la
     * règle d'autorisation du chemin ({@code SecurityConfiguration#anonymousAdmittedBy}). Propre à ce filtre : l'attribut
     * de l'autre route n'ouvre pas celle-ci. Le filtre compare le chemin brut de la requête, alors que l'autorisation
     * s'applique au chemin décodé : un chemin écrit autrement (pourcentage, point-virgule, barre) n'est pas admis ici, ne
     * porte donc pas l'attribut, et reçoit {@code 401}.
     */
    static final String ADMITTED = PassengerLoginAccessFilter.class.getName() + ".ADMITTED";

    private final PassengerLoginAccess access;
    private final ProblemResponses problems;

    PassengerLoginAccessFilter(PassengerLoginAccess access, ProblemResponses problems) {
        this.access = access;
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!HttpMethod.POST.matches(request.getMethod()) || !PATH.equals(pathWithinApplication(request))) {
            chain.doFilter(request, response);
            return;
        }
        if (!isWithoutAccount(SecurityContextHolder.getContext().getAuthentication())) {
            problems.handle(request, response, new AccessDeniedException("Route publique : aucun rôle admis."));
            return;
        }
        if (!access.isOpen()) {
            problems.commence(request, response, new InsufficientAuthenticationException("Route fermée."));
            return;
        }
        AnonymousRateLimiter.Decision decision = access.admit(request.getRemoteAddr());
        if (!decision.allowed()) {
            problems.rateLimited(request, response, decision.retryAfterSeconds());
            return;
        }
        request.setAttribute(ADMITTED, Boolean.TRUE);
        chain.doFilter(request, response);
    }

    private static boolean isWithoutAccount(Authentication authentication) {
        return authentication == null || authentication instanceof AnonymousAuthenticationToken;
    }

    private static String pathWithinApplication(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        return contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)
                ? uri.substring(contextPath.length())
                : uri;
    }
}
