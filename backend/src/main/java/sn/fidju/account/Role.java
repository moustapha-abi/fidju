package sn.fidju.account;

import java.util.Optional;

/**
 * Les sept rôles du contrat d'API (extension {@code x-roles} de {@code docs/api/openapi.yaml}).
 *
 * <p>Ce sont des rôles de royaume Keycloak, de même nom. Tout autre rôle porté par un jeton
 * ({@code default-roles-fidju}, {@code offline_access}…) est ignoré par le cœur. Une route déclare ses rôles par
 * {@code @PreAuthorize("hasAnyRole('OPERATOR', 'ADMIN')")}, avec les noms de cette énumération.
 */
public enum Role {
    PASSENGER,
    DRIVER,
    OPERATOR,
    FLEET_MANAGER,
    SUPPORT,
    ADMIN,
    TABLET;

    /** Préfixe des autorités Spring Security, attendu par {@code hasRole} et {@code hasAnyRole}. */
    public static final String AUTHORITY_PREFIX = "ROLE_";

    /** Nom de l'autorité Spring Security correspondante, par exemple {@code ROLE_ADMIN}. */
    public String authority() {
        return AUTHORITY_PREFIX + name();
    }

    /** Rôle du contrat portant exactement ce nom, ou vide pour tout autre nom (sensible à la casse). */
    public static Optional<Role> fromName(String name) {
        if (name == null) {
            return Optional.empty();
        }
        for (Role role : values()) {
            if (role.name().equals(name)) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }
}
