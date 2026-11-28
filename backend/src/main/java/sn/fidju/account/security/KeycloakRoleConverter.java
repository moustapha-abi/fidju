package sn.fidju.account.security;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import sn.fidju.account.Role;

/**
 * Convertit les rôles de royaume Keycloak ({@code realm_access.roles}) en autorités {@code ROLE_*}.
 *
 * <p>Seuls les sept rôles du contrat sont retenus, et parmi eux seuls ceux que le client émetteur ({@code azp}) a le
 * droit de faire valoir ({@link ClientRolePolicy}). Tout le reste est ignoré.
 */
final class KeycloakRoleConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    static final String REALM_ACCESS_CLAIM = "realm_access";
    static final String ROLES_KEY = "roles";
    static final String AUTHORIZED_PARTY_CLAIM = "azp";

    private final ClientRolePolicy policy;

    KeycloakRoleConverter(ClientRolePolicy policy) {
        this.policy = policy;
    }

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        Set<Role> allowed = policy.allowedRoles(jwt.getClaimAsString(AUTHORIZED_PARTY_CLAIM));
        if (allowed.isEmpty()) {
            return List.of();
        }
        Set<Role> granted = EnumSet.noneOf(Role.class);
        for (String name : realmRoles(jwt)) {
            Role.fromName(name).filter(allowed::contains).ifPresent(granted::add);
        }
        return granted.stream()
                .map(role -> (GrantedAuthority) new SimpleGrantedAuthority(role.authority()))
                .toList();
    }

    /** Rôles de royaume portés par le jeton, avant tout filtrage par le client émetteur. */
    static List<String> realmRoles(Jwt jwt) {
        Object realmAccess = jwt.getClaims().get(REALM_ACCESS_CLAIM);
        if (!(realmAccess instanceof Map<?, ?> map) || !(map.get(ROLES_KEY) instanceof Collection<?> roles)) {
            return List.of();
        }
        return roles.stream().filter(String.class::isInstance).map(String.class::cast).toList();
    }
}
