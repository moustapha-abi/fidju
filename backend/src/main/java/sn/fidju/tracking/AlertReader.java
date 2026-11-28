package sn.fidju.tracking;

import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import sn.fidju.account.Role;

/**
 * Appelant d'une route des alertes : le {@code sub} de son jeton ({@link TrackingActor#requiredUserId()}) et ses rôles du
 * contrat, qui décident des types d'alerte qu'il voit ({@link AlertVisibility}).
 */
record AlertReader(UUID userId, Set<Role> roles) {

    AlertReader {
        roles = Set.copyOf(roles);
    }

    /** Appelant de la requête en cours ; {@code sub} absent ou qui n'est pas un UUID : {@code 403 FORBIDDEN}. */
    static AlertReader current() {
        UUID userId = TrackingActor.requiredUserId();
        Set<String> authorities = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toUnmodifiableSet());
        Set<Role> roles = Arrays.stream(Role.values())
                .filter(role -> authorities.contains(role.authority()))
                .collect(Collectors.toUnmodifiableSet());
        return new AlertReader(userId, roles);
    }
}
