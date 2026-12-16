package sn.fidju.account;

import java.util.Optional;

/**
 * Rôle de royaume Keycloak qui n'est pas un rôle du contrat ({@link Role}) : le cœur ne le lit jamais dans un jeton (il
 * l'ignore, voir {@link Role}), il l'attribue seulement, pour le compte d'un passager.
 *
 * <p>Liste fermée de l'ADR 0086 (« rôles techniques ») : {@code offline_access}, <b>pour les seuls comptes passagers</b>
 * et le seul client {@code fidju-passenger-app}. Il est donné à chaque compte passager, jamais par le rôle par défaut du
 * royaume (constat C20). {@code default-roles-fidju} (rôle par défaut) est l'autre rôle technique de l'ADR ; le cœur ne
 * l'attribue pas.
 *
 * <p>Seul {@link PassengerAccounts} en attribue, par {@link KeycloakAdmin#assignRealmRoles(java.util.UUID,
 * java.util.Set, java.util.Set)}. Les comptes du personnel passent par {@link KeycloakAdmin#assignRealmRoles(java.util.UUID,
 * java.util.Set)}, qui n'en porte aucun : ils n'en reçoivent donc jamais.
 */
enum TechnicalRole {
    /** Session hors ligne de Keycloak (ADR 0086) : 30 jours d'inactivité, 90 jours au plus, réservée aux passagers. */
    OFFLINE_ACCESS("offline_access");

    private final String realmRoleName;

    TechnicalRole(String realmRoleName) {
        this.realmRoleName = realmRoleName;
    }

    /** Nom du rôle dans le royaume Keycloak. */
    String realmRoleName() {
        return realmRoleName;
    }

    /** Rôle technique portant exactement ce nom, ou vide pour tout autre nom (sensible à la casse). */
    static Optional<TechnicalRole> fromName(String name) {
        for (TechnicalRole role : values()) {
            if (role.realmRoleName.equals(name)) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }
}
