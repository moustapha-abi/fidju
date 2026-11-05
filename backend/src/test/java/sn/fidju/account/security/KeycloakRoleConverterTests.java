package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import sn.fidju.account.Role;

class KeycloakRoleConverterTests {

    private final KeycloakRoleConverter converter = new KeycloakRoleConverter(new ClientRolePolicy(
            Map.of(
                    "fidju-driver-app", Set.of(Role.DRIVER),
                    "fidju-backoffice", Set.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN)),
            "^fidju-tablette-[a-z0-9-]+$",
            false));

    @Test
    void keepsContractRolesAllowedForTheClient() {
        assertThat(names(converter.convert(jwt("fidju-backoffice", Map.of("roles",
                        List.of("default-roles-fidju", "OPERATOR", "SUPPORT"))))))
                .containsExactlyInAnyOrder("ROLE_OPERATOR", "ROLE_SUPPORT");
    }

    @Test
    void ignoresRolesOutsideTheContract() {
        assertThat(converter.convert(jwt("fidju-backoffice", Map.of("roles",
                        List.of("default-roles-fidju", "offline_access", "uma_authorization", "admin", "ROLE_ADMIN")))))
                .isEmpty();
    }

    @Test
    void removesRolesNotAllowedForTheClient() {
        assertThat(names(converter.convert(jwt("fidju-driver-app", Map.of("roles", List.of("DRIVER", "ADMIN"))))))
                .containsExactly("ROLE_DRIVER");
    }

    /**
     * Le client d'une tablette garde DRIVER et TABLET ; le rôle admis selon le flux, et le refus d'un jeton qui porte les
     * deux, sont contrôlés ensuite par {@code CallingTabletFilter}.
     */
    @Test
    void tabletClientKeepsOnlyDriverAndTablet() {
        assertThat(names(converter.convert(jwt("fidju-tablette-dev-2", Map.of("roles", List.of("TABLET", "ADMIN"))))))
                .containsExactly("ROLE_TABLET");
        assertThat(names(converter.convert(jwt("fidju-tablette-dev-2", Map.of("roles", List.of("DRIVER", "OPERATOR"))))))
                .containsExactly("ROLE_DRIVER");
    }

    @Test
    void unknownClientGetsNothing() {
        assertThat(converter.convert(jwt("inconnu", Map.of("roles", List.of("ADMIN"))))).isEmpty();
        assertThat(converter.convert(jwt(null, Map.of("roles", List.of("ADMIN"))))).isEmpty();
    }

    @Test
    void toleratesMissingOrMalformedRealmAccess() {
        assertThat(converter.convert(jwt("fidju-backoffice", null))).isEmpty();
        assertThat(converter.convert(jwt("fidju-backoffice", Map.of("roles", "ADMIN")))).isEmpty();
        assertThat(names(converter.convert(jwt("fidju-backoffice", Map.of("roles", List.of(42, "ADMIN"))))))
                .containsExactly("ROLE_ADMIN");
    }

    private static Jwt jwt(String azp, Map<String, Object> realmAccess) {
        Jwt.Builder builder = Jwt.withTokenValue("jeton")
                .header("alg", "RS256")
                .subject("sujet")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300));
        if (azp != null) {
            builder.claim("azp", azp);
        }
        if (realmAccess != null) {
            builder.claim("realm_access", realmAccess);
        }
        return builder.build();
    }

    private static List<String> names(Collection<GrantedAuthority> authorities) {
        return authorities.stream().map(GrantedAuthority::getAuthority).toList();
    }
}
