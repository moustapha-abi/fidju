package sn.fidju.driver;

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
 * C'est l'identifiant du chauffeur ({@code Shift.driverId}, ADR 0015) et de l'appelant auquel une clé
 * {@code Idempotency-Key} est rattachée. Jamais le nom, le matricule ni le numéro de téléphone.
 */
final class DriverActor {

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private DriverActor() {}

    /**
     * {@code sub} du jeton de la requête en cours, qui doit être un UUID. Sinon, refus d'accès rendu
     * {@code 403 FORBIDDEN} par la sécurité du cœur, avec le corps habituel ; le {@code sub} reçu n'est recopié ni dans
     * la réponse, ni dans les journaux (même règle que l'administration du tarif, C79).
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

    /** Autorités de la requête en cours ({@code ROLE_*}) ; vide sans authentification. */
    static Set<String> currentAuthorities() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return Set.of();
        }
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toUnmodifiableSet());
    }
}
