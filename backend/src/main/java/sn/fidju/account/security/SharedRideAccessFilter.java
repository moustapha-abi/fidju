package sn.fidju.account.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import sn.fidju.shared.SharedRidePath;

/**
 * Admission des appels à {@code getSharedRide} (route publique, {@code GET /api/v1/shared-rides/{shareToken}}) : limite
 * par adresse IP, en mémoire, avant toute lecture en base. Jeton d'accès valide présenté : {@code 403 FORBIDDEN}
 * ({@code x-roles} vide). Limite non configurée : {@code 429 RATE_LIMITED} sans {@code Retry-After}. Seuil dépassé :
 * {@code 429 RATE_LIMITED} avec {@code Retry-After}. L'adresse est celle que voit le proxy inverse de confiance ; elle
 * n'est ni journalisée ni gardée au-delà de la fenêtre. Le chemin reçu ici ne porte plus le jeton de partage. Le chemin
 * est reconnu par la même règle que le masquage ({@link SharedRidePath}), encodé compris : compté et admis de même.
 */
final class SharedRideAccessFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(SharedRideAccessFilter.class);

    /** Motif de la règle d'autorisation : un seul segment après le préfixe. */
    static final String PATH = "/api/v1/shared-rides/*";

    /** Attribut posé quand l'appel a passé ce filtre ; exigé par la règle d'autorisation du chemin. */
    static final String ADMITTED = SharedRideAccessFilter.class.getName() + ".ADMITTED";

    private final AnonymousRateLimiter limiter;
    private final ProblemResponses problems;

    SharedRideAccessFilter(SharedRideAccessProperties properties, Clock clock, ProblemResponses problems) {
        this.limiter = properties.isComplete()
                ? AnonymousRateLimiter.perAddressOnly(clock, properties.perIpLimit(), properties.perIpWindow())
                : null;
        this.problems = problems;
        if (limiter == null) {
            LOG.warn(
                    "Route getSharedRide fermée : limite de débit non configurée. Propriétés manquantes : {}. Les"
                            + " appels reçoivent 429 RATE_LIMITED.",
                    properties.missing());
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!HttpMethod.GET.matches(request.getMethod()) || !isSharedRide(request)) {
            chain.doFilter(request, response);
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && !(authentication instanceof AnonymousAuthenticationToken)) {
            problems.handle(request, response, new AccessDeniedException("Route publique : aucun rôle admis."));
            return;
        }
        if (limiter == null) {
            problems.sharedRideClosed(request, response);
            return;
        }
        AnonymousRateLimiter.Decision decision = limiter.tryAcquire(request.getRemoteAddr());
        if (!decision.allowed()) {
            problems.rateLimited(request, response, decision.retryAfterSeconds());
            return;
        }
        request.setAttribute(ADMITTED, Boolean.TRUE);
        chain.doFilter(request, response);
    }

    private static boolean isSharedRide(HttpServletRequest request) {
        String uri = request.getRequestURI();
        int start = SharedRidePath.tokenStart(uri, request.getContextPath());
        return start >= 0 && uri.indexOf('/', start) < 0;
    }
}
