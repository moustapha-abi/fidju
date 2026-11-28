package sn.fidju.notification;

import java.util.Objects;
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
 * Appelant de {@code registerPushDevice} et {@code unregisterPushDevice} : le {@code sub} du jeton d'accès (identifiant
 * technique du compte Keycloak, un UUID : le compte auquel l'installation est rattachée et l'appelant auquel une clé
 * {@code Idempotency-Key} est rattachée) et ses rôles du contrat, par leur nom ({@code PASSENGER}, {@code DRIVER}...).
 * Jamais le nom, le matricule ni le numéro.
 *
 * <p>Les rôles sont lus par leur nom d'autorité ({@code ROLE_<nom>}) et non par l'énumération du module Comptes : ce
 * module dépend déjà du module Notifications (envoi du code SMS), une dépendance inverse créerait un cycle.
 *
 * @param roles noms des rôles du contrat portés par le jeton
 */
record PushDeviceCaller(UUID userId, Set<String> roles) {

    private static final String AUTHORITY_PREFIX = "ROLE_";

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    PushDeviceCaller {
        Objects.requireNonNull(userId, "userId");
        roles = Set.copyOf(roles);
    }

    /**
     * Appelant de la requête en cours. Un {@code sub} absent ou qui n'est pas un UUID est un refus d'accès, rendu
     * {@code 403 FORBIDDEN} par la sécurité du cœur ; le {@code sub} reçu n'est recopié ni dans la réponse ni dans les
     * journaux.
     *
     * @throws AccessDeniedException si l'appel n'a pas de jeton ou si son {@code sub} n'est pas un UUID
     */
    static PushDeviceCaller current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String subject = authentication != null && authentication.getPrincipal() instanceof Jwt jwt
                ? jwt.getSubject()
                : null;
        if (subject == null || !UUID_FORM.matcher(subject).matches()) {
            throw new AccessDeniedException("Appelant non identifié.");
        }
        Set<String> roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith(AUTHORITY_PREFIX))
                .map(authority -> authority.substring(AUTHORITY_PREFIX.length()))
                .collect(Collectors.toUnmodifiableSet());
        return new PushDeviceCaller(UUID.fromString(subject), roles);
    }

    @Override
    public String toString() {
        return "PushDeviceCaller[userId=" + userId + ", roles=" + roles + "]";
    }
}
