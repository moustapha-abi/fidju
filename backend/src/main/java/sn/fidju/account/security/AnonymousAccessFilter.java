package sn.fidju.account.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Admission des appels sans compte à {@code createPriceEstimate} et {@code listLandmarks} (ADR 0061, décision 3 ;
 * contrat 3.9.0, section « Sécurité et rôles »). Placé après l'authentification du jeton et ses contrôles d'entrée.
 *
 * <p>Pour une de ces deux opérations ({@link AnonymousOperation}), sans authentification :
 *
 * <ol>
 *   <li>un en-tête {@code Authorization} présent (même qui n'est pas un jeton {@code Bearer}) : {@code 401
 *       UNAUTHENTICATED}, jamais de repli sur l'appel anonyme ; un jeton {@code Bearer} invalide ou expiré a déjà été
 *       refusé par l'authentification du jeton ;
 *   <li>limite de débit non configurée pour l'opération : {@code 401 UNAUTHENTICATED}, l'accès reste fermé
 *       ({@link AnonymousAccess}) ;
 *   <li>seuil dépassé, par adresse ou au total : {@code 429 RATE_LIMITED} avec {@code Retry-After} ;
 *   <li>sinon l'appel est admis : l'attribut {@link #ADMITTED} est posé sur la requête, que la règle d'autorisation de la
 *       route exige pour laisser passer un appel sans authentification.
 * </ol>
 *
 * <p>Tout appel sans jeton est compté, quelle que soit sa réponse. Les appels avec un jeton ne le sont pas. L'adresse
 * est celle de la requête telle que la voit le cœur ({@code getRemoteAddr}), c'est-à-dire, derrière le proxy inverse de
 * confiance, celle qu'il a transmise ({@code server.forward-headers-strategy: native}). Elle n'est ni journalisée ni
 * conservée au-delà de la fenêtre du compteur en mémoire.
 */
final class AnonymousAccessFilter extends OncePerRequestFilter {

    /** Attribut de requête posé quand l'appel sans jeton est admis ; lu par la règle d'autorisation de la route. */
    static final String ADMITTED = AnonymousAccessFilter.class.getName() + ".ADMITTED";

    private final AnonymousAccess access;
    private final ProblemResponses problems;

    AnonymousAccessFilter(AnonymousAccess access, ProblemResponses problems) {
        this.access = access;
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<AnonymousOperation> operation = AnonymousOperation.of(request);
        if (operation.isEmpty() || !isWithoutAccount(SecurityContextHolder.getContext().getAuthentication())) {
            chain.doFilter(request, response);
            return;
        }
        if (request.getHeader(HttpHeaders.AUTHORIZATION) != null || !access.isOpen(operation.get())) {
            problems.commence(request, response, new InsufficientAuthenticationException("Authentification requise."));
            return;
        }
        AnonymousRateLimiter.Decision decision = access.admit(operation.get(), request.getRemoteAddr());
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
}
