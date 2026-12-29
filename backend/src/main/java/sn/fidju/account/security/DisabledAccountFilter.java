package sn.fidju.account.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.UserDirectory;

/**
 * Refus des jetons d'un compte désactivé (contrat, section « Sécurité et rôles » : « Un compte désactivé (chauffeur ou
 * back-office) est refusé par l'API ({@code 403 ACCOUNT_DISABLED}) même si son jeton n'a pas encore expiré » ;
 * {@code deactivateUser} ; ADR 0010).
 *
 * <p>Placé juste après l'authentification du jeton, avant les contrôles d'entrée des jetons {@code DRIVER} et
 * {@code TABLET} ({@link CallingTabletFilter}), le contrôle des rôles de la route et toute lecture du corps ou de la clé
 * {@code Idempotency-Key} : ses refus ne sont jamais mémorisés. L'état actif est relu à chaque requête dans l'annuaire du
 * module ({@link UserDirectory}, table {@code users}, lecture par la clé primaire), sans cache : le refus est immédiat
 * après {@code deactivateUser}, comme celui d'une tablette révoquée. Même règle que la trame {@code CONNECT} de STOMP
 * ({@link StompAccessInterceptor}) : un sujet absent de l'annuaire (compte de service d'une tablette, passager qui n'a
 * pas encore de compte local) n'est pas concerné ; un sujet qui n'est pas un UUID est laissé aux contrôles suivants.
 *
 * <p>Journal : le seul identifiant du compte ; jamais le jeton ni ses revendications.
 */
final class DisabledAccountFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(DisabledAccountFilter.class);

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final UserDirectory users;
    private final ProblemResponses problems;
    private final DeletionReplayAccess deletionReplays;

    DisabledAccountFilter(UserDirectory users, ProblemResponses problems, DeletionReplayAccess deletionReplays) {
        this.users = users;
        this.deletionReplays = deletionReplays;
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken token) {
            String subject = token.getToken().getSubject();
            if (subject != null && UUID_FORM.matcher(subject).matches()) {
                UUID userId = UUID.fromString(subject);
                Optional<DirectoryUser> account = users.findById(userId);
                // Compte effacé : plus de ligne dans l'annuaire, son jeton reçoit 401 (requestMyAccountDeletion).
                if (account.isEmpty() && deletionReplays.isErasedAccount(userId)) {
                    LOG.warn("Jeton refusé (UNAUTHENTICATED) : compte {} effacé.", userId);
                    SecurityContextHolder.clearContext();
                    problems.commence(request, response, new InsufficientAuthenticationException("Compte effacé."));
                    return;
                }
                if (account.isPresent() && !account.get().enabled() && !isDeletionReplay(request, userId)) {
                    LOG.warn("Jeton refusé (ACCOUNT_DISABLED) : compte {} désactivé.", userId);
                    SecurityContextHolder.clearContext();
                    problems.accountDisabled(request, response);
                    return;
                }
            }
        }
        chain.doFilter(request, response);
    }

    /** Chemin et méthode exacts de {@code requestMyAccountDeletion}, avec la clé de la demande de ce compte. */
    private boolean isDeletionReplay(HttpServletRequest request, UUID userId) {
        String key = request.getHeader("Idempotency-Key");
        return "POST".equals(request.getMethod())
                && request.getRequestURI().equals(request.getContextPath() + DeletionReplayAccess.REQUEST_PATH)
                && key != null
                && UUID_FORM.matcher(key).matches()
                && deletionReplays.isReplayOfDeletion(userId, UUID.fromString(key));
    }
}
