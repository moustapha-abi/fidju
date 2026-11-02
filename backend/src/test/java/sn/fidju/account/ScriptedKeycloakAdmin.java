package sn.fidju.account;

import java.util.Set;
import java.util.UUID;

/**
 * Faux Keycloak des tests : celui du cœur ({@link FakeKeycloakAdmin}), avec des échecs à la demande pour éprouver la
 * compensation.
 */
class ScriptedKeycloakAdmin extends FakeKeycloakAdmin {

    private volatile boolean failRoleAssignment;
    private volatile boolean failDeletion;

    void failRoleAssignment(boolean fail) {
        failRoleAssignment = fail;
    }

    void failDeletion(boolean fail) {
        failDeletion = fail;
    }

    /** Aucun compte, aucun échec programmé. */
    void reset() {
        failRoleAssignment = false;
        failDeletion = false;
        clear();
    }

    @Override
    public void assignRealmRoles(UUID userId, Set<Role> roles) {
        if (failRoleAssignment) {
            throw new KeycloakAdminException("Échec simulé : attribution des rôles.", 500);
        }
        super.assignRealmRoles(userId, roles);
    }

    @Override
    public void deleteUser(UUID userId) {
        if (failDeletion) {
            throw new KeycloakAdminException("Échec simulé : suppression du compte.", 503);
        }
        super.deleteUser(userId);
    }
}
