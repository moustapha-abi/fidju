package sn.fidju.payment;

import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Appelant d'une route du module : le {@code sub} du jeton d'accès, identifiant technique du compte Keycloak (un UUID).
 * C'est l'identifiant du chauffeur ({@code rides.driver_id}, ADR 0015), l'auteur de l'encaissement et l'appelant auquel
 * une clé {@code Idempotency-Key} est rattachée. Jamais le nom, le matricule ni le numéro.
 */
final class PaymentCaller {

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private PaymentCaller() {}

    /**
     * {@code sub} du jeton de la requête en cours, qui doit être un UUID. Sinon, refus d'accès rendu
     * {@code 403 FORBIDDEN} par la sécurité du cœur ; le {@code sub} reçu n'est recopié ni dans la réponse, ni dans les
     * journaux.
     *
     * @throws AccessDeniedException si l'appel n'a pas de jeton ou si son {@code sub} n'est pas un UUID
     */
    static UUID requiredUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            String subject = jwt.getSubject();
            if (subject != null && UUID_FORM.matcher(subject).matches()) {
                return UUID.fromString(subject);
            }
        }
        throw new AccessDeniedException("Appelant non identifié.");
    }

    /**
     * Appelant de la requête en cours, lecteur des paiements rendus par la réponse : son {@code sub} et ses autorités
     * ({@code ROLE_*}).
     *
     * @throws AccessDeniedException si l'appel n'a pas de jeton ou si son {@code sub} n'est pas un UUID
     */
    static PaymentReader currentReader() {
        UUID userId = requiredUserId();
        Set<String> authorities = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toUnmodifiableSet());
        return new PaymentReader(userId, authorities);
    }
}
