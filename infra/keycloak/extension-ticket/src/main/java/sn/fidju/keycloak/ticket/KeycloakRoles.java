package sn.fidju.keycloak.ticket;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import org.keycloak.models.GroupModel;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserModel;

/** Rôles EFFECTIFS d'un compte : rôles directs, rôles des groupes (et de leurs parents), rôles composites développés. */
final class KeycloakRoles {

    /** Garde-fou contre un graphe de rôles démesuré ou cyclique : au-delà, on renonce (donc refus). */
    private static final int MAX_ROLES = 1000;

    private KeycloakRoles() {
    }

    /** @return les rôles effectifs, ou vide si le graphe dépasse la borne (traité comme « pas un passager »). */
    static Optional<Set<AccountRules.Role>> effective(RealmModel realm, UserModel user) {
        Deque<RoleModel> todo = new ArrayDeque<>();
        user.getRoleMappingsStream().forEach(todo::add);
        user.getGroupsStream().forEach(group -> {
            for (GroupModel g = group; g != null; g = g.getParent()) {
                g.getRoleMappingsStream().forEach(todo::add);
            }
        });
        // Le rôle par défaut du royaume compte aussi, même s'il n'est pas relié au compte : un rôle technique
        // qui contiendrait autre chose doit provoquer le refus.
        if (realm.getDefaultRole() != null) {
            todo.add(realm.getDefaultRole());
        }

        Set<String> seen = new HashSet<>();
        Set<AccountRules.Role> result = new LinkedHashSet<>();
        while (!todo.isEmpty()) {
            RoleModel role = todo.poll();
            if (!seen.add(role.getId())) {
                continue;
            }
            if (seen.size() > MAX_ROLES) {
                return Optional.empty();
            }
            result.add(new AccountRules.Role(role.getName(), role.isClientRole()));
            if (role.isComposite()) {
                role.getCompositesStream().forEach(todo::add);
            }
        }
        return Optional.of(result);
    }
}
