package sn.fidju.ride;

import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import sn.fidju.account.Role;
import sn.fidju.shared.CallingTablet;

/**
 * Appelant d'une route du module : le {@code sub} du jeton d'accès, identifiant technique du compte Keycloak (un UUID),
 * et ses rôles du contrat. Le {@code sub} est l'identifiant du chauffeur ({@code rides.driver_id}, ADR 0015) et de
 * l'appelant auquel une clé {@code Idempotency-Key} est rattachée. Jamais le nom, le matricule ni le numéro.
 */
final class RideCaller {

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private RideCaller() {}

    /**
     * {@code sub} du jeton de la requête en cours, qui doit être un UUID. Sinon, refus d'accès rendu
     * {@code 403 FORBIDDEN} par la sécurité du cœur, avec le corps habituel ; le {@code sub} reçu n'est recopié ni dans
     * la réponse, ni dans les journaux.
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

    /** Lecteur d'une course : l'appelant de la requête en cours et ses rôles du contrat. */
    static RideReader reader() {
        UUID userId = requiredUserId();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Set<String> authorities = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toUnmodifiableSet());
        Set<Role> roles = Arrays.stream(Role.values())
                .filter(role -> authorities.contains(role.authority()))
                .collect(Collectors.toUnmodifiableSet());
        // Véhicule de la tablette appelante, pour le seul rôle DRIVER (règle « Tablette appelante ») ; un chauffeur sans
        // tablette résolue ne voit aucune course.
        UUID callingVehicle = roles.contains(Role.DRIVER)
                ? CallingTablet.current().map(CallingTablet::vehicleId).orElse(null)
                : null;
        return new RideReader(userId, roles, callingVehicle);
    }
}
