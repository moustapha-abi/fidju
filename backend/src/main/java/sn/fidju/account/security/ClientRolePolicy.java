package sn.fidju.account.security;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sn.fidju.account.Role;

/**
 * Rôles qu'un client émetteur ({@code azp}) a le droit de faire valoir auprès du cœur (issue #50).
 *
 * <p>Un rôle porté par le jeton mais non autorisé pour son client est retiré : un compte {@code ADMIN} qui se connecte
 * par l'app chauffeur n'obtient aucun rôle du back-office. Le client de développement {@code fidju-dev-cli} n'est
 * reconnu que dans le profil {@code dev}, même s'il figure dans la configuration d'un autre profil.
 *
 * <p>Un client de tablette (identifiant conforme à {@code fidju.security.tablet-client-pattern}) peut faire valoir
 * {@code DRIVER} et {@code TABLET}, et eux seuls (ADR 0040, point 1). Le rôle effectivement admis dépend ensuite du flux
 * qui a produit le jeton, contrôlé par {@link CallingTabletFilter} (contrat 3.2.0, « Rôles selon le flux »).
 */
final class ClientRolePolicy {

    static final String DEV_CLI_CLIENT_ID = "fidju-dev-cli";

    private static final Logger LOG = LoggerFactory.getLogger(ClientRolePolicy.class);

    private final Map<String, Set<Role>> rolesByClient;
    private final Pattern tabletClientPattern;

    ClientRolePolicy(Map<String, Set<Role>> rolesByClient, String tabletClientPattern, boolean devProfileActive) {
        Map<String, Set<Role>> copy = new LinkedHashMap<>();
        rolesByClient.forEach((clientId, roles) -> {
            if (DEV_CLI_CLIENT_ID.equals(clientId) && !devProfileActive) {
                LOG.warn("Client {} configuré hors du profil dev : ignoré, ses jetons sont refusés", DEV_CLI_CLIENT_ID);
                return;
            }
            copy.put(clientId, roles == null ? Set.of() : Set.copyOf(roles));
        });
        this.rolesByClient = Map.copyOf(copy);
        this.tabletClientPattern = tabletClientPattern == null || tabletClientPattern.isBlank()
                ? null
                : Pattern.compile(tabletClientPattern);
    }

    /** Vrai si ce client émetteur est connu dans cet environnement. */
    boolean isKnownClient(String clientId) {
        return !allowedRoles(clientId).isEmpty();
    }

    /** Rôles que ce client peut faire valoir ; vide pour un client absent, inconnu ou refusé. */
    Set<Role> allowedRoles(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            return Set.of();
        }
        if (DEV_CLI_CLIENT_ID.equals(clientId) && !rolesByClient.containsKey(clientId)) {
            return Set.of();
        }
        Set<Role> allowed = EnumSet.noneOf(Role.class);
        allowed.addAll(rolesByClient.getOrDefault(clientId, Set.of()));
        if (tabletClientPattern != null && tabletClientPattern.matcher(clientId).matches()) {
            allowed.add(Role.DRIVER);
            allowed.add(Role.TABLET);
        }
        return Set.copyOf(allowed);
    }
}
