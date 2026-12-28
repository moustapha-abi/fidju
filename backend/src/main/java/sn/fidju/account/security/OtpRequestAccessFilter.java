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
 * Limite par adresse IP de {@code requestOtp} ({@code POST /api/v1/auth/otp/requests}, route publique), avant tout
 * traitement. Chemin exact et méthode du contrat seulement. Jeton valide présenté : {@code 403 FORBIDDEN}, quel que soit
 * le rôle, {@code TABLET} compris ({@code x-roles} est vide : aucun rôle n'est admis, même règle que sur
 * {@code createPriceEstimate} et {@code listLandmarks} pour un rôle absent de {@code x-roles}) ; ce refus passe avant le
 * contrôle de route fermée et avant toute lecture du corps. Route fermée ({@link OtpRequestAccess#isOpen}) : {@code 401
 * UNAUTHENTICATED}. Seuil dépassé : {@code 429 RATE_LIMITED} avec {@code Retry-After}. Un jeton présenté est contrôlé
 * avant ce filtre, comme sur toute route (invalide : {@code 401}).
 *
 * <p><b>Passage unique</b> : une demande qui attend sa durée minimale sans fil tenu (réponse asynchrone, issue #516) repasse
 * dans la chaîne de sécurité en répartition {@code ASYNC} ; ce filtre ne la rejoue pas (la limite par adresse n'est
 * comptée qu'une fois), et la règle d'autorisation du chemin retrouve l'attribut {@link #ADMITTED} posé au premier
 * passage, porté par la requête.
 *
 * <p>Les limites par numéro et globale de SMS, et l'idempotence, sont appliquées par le service et le contrôleur du
 * module : un rejeu servi depuis la mémoire compte ici, et nulle part ailleurs.
 */
final class OtpRequestAccessFilter extends OncePerRequestFilter {

    /** Chemin de l'opération {@code requestOtp} ; la règle d'autorisation l'ouvre sans jeton. */
    static final String PATH = "/api/v1/auth/otp/requests";

    /**
     * Attribut de requête posé quand l'appel a passé ce filtre (jeton absent, route ouverte, limite respectée) ; exigé par la
     * règle d'autorisation du chemin ({@code SecurityConfiguration#anonymousAdmittedBy}). Propre à ce filtre : l'attribut
     * de l'autre route n'ouvre pas celle-ci. Le filtre compare le chemin brut de la requête, alors que l'autorisation
     * s'applique au chemin décodé : un chemin écrit autrement (pourcentage, point-virgule, barre) n'est pas admis ici, ne
     * porte donc pas l'attribut, et reçoit {@code 401}.
     */
    static final String ADMITTED = OtpRequestAccessFilter.class.getName() + ".ADMITTED";

    private final OtpRequestAccess access;
    private final ProblemResponses problems;

    OtpRequestAccessFilter(OtpRequestAccess access, ProblemResponses problems) {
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
