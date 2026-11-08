package sn.fidju.account.security;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import sn.fidju.account.Role;
import sn.fidju.account.security.ProblemResponses.TabletRefusal;
import sn.fidju.fleet.TabletDirectory;
import sn.fidju.fleet.TabletIdentity;

/**
 * Contrôles d'entrée des jetons {@code DRIVER} et {@code TABLET} (contrat 3.2.0, section « Sécurité et rôles » ; ADR
 * 0040, points 3 et 5), communs à l'API REST ({@link CallingTabletFilter}) et à la connexion STOMP
 * ({@link StompAccessInterceptor}). Dans cet ordre :
 *
 * <ol>
 *   <li><strong>Rôle selon le flux</strong> : jeton qui porte à la fois {@code DRIVER} et {@code TABLET}, quel que soit
 *       son client ; {@code TABLET} d'un jeton d'utilisateur ; {@code DRIVER} du jeton d'un compte de service
 *       ({@link ServiceAccountTokens}) : {@code FORBIDDEN} ;
 *   <li><strong>Tablette identifiée</strong> : client émetteur ({@code azp}) qui n'est pas un client de tablette, ou
 *       client d'une tablette sans fiche dans la flotte : {@code TABLET_IDENTITY_REQUIRED} ;
 *   <li><strong>Tablette non révoquée</strong> : {@code TABLET_REVOKED}, y compris pour un jeton émis avant la
 *       révocation ; la fiche est relue à chaque appel, sans cache ({@link TabletDirectory}).
 * </ol>
 *
 * <p>Un jeton qui ne fait valoir ni {@code DRIVER} ni {@code TABLET} n'est pas concerné (sauf s'il porte les deux
 * rôles). Ne journalise rien : l'appelant journalise le refus.
 */
final class TabletEntryControls {

    private final TabletDirectory tablets;
    private final ServiceAccountTokens serviceAccounts;

    TabletEntryControls(TabletDirectory tablets, ServiceAccountTokens serviceAccounts) {
        this.tablets = tablets;
        this.serviceAccounts = serviceAccounts;
    }

    /**
     * Résultat des contrôles : refus (code et motif interne, pour le journal), ou admission avec la tablette appelante,
     * ou jeton non concerné (ni refus ni tablette).
     *
     * @param refusal code du refus, {@code null} si le jeton est admis ou non concerné
     * @param reason motif du refus pour le journal, sans rien du jeton
     * @param client client émetteur ({@code azp}), pour le journal
     * @param tablet fiche de la tablette, connue pour une admission et pour un refus {@code TABLET_REVOKED}
     */
    record Outcome(TabletRefusal refusal, String reason, String client, TabletIdentity tablet) {

        boolean refused() {
            return refusal != null;
        }

        static Outcome notConcerned(String client) {
            return new Outcome(null, null, client, null);
        }

        static Outcome admitted(String client, TabletIdentity tablet) {
            return new Outcome(null, null, client, tablet);
        }

        static Outcome refuse(TabletRefusal refusal, String reason, String client, TabletIdentity tablet) {
            return new Outcome(refusal, reason, client, tablet);
        }
    }

    /** Contrôles d'un jeton authentifié, d'après ses revendications et les autorités qui lui ont été accordées. */
    Outcome check(Jwt jwt, Collection<? extends GrantedAuthority> authorities) {
        String client = jwt.getClaimAsString(KeycloakRoleConverter.AUTHORIZED_PARTY_CLAIM);

        // 1. Rôle selon le flux.
        Set<String> carried = Set.copyOf(KeycloakRoleConverter.realmRoles(jwt));
        if (carried.contains(Role.DRIVER.name()) && carried.contains(Role.TABLET.name())) {
            return Outcome.refuse(TabletRefusal.FORBIDDEN, "jeton portant DRIVER et TABLET", client, null);
        }
        boolean driver = grants(authorities, Role.DRIVER);
        boolean tablet = grants(authorities, Role.TABLET);
        if (!driver && !tablet) {
            return Outcome.notConcerned(client);
        }
        boolean serviceAccount = serviceAccounts.isServiceAccountToken(jwt);
        if (tablet && !serviceAccount) {
            return Outcome.refuse(TabletRefusal.FORBIDDEN, "TABLET d'un jeton d'utilisateur", client, null);
        }
        if (driver && serviceAccount) {
            return Outcome.refuse(TabletRefusal.FORBIDDEN, "DRIVER d'un compte de service", client, null);
        }

        // 2. Tablette identifiée, 3. non révoquée : fiche relue à chaque appel.
        Optional<TabletIdentity> identity = tablets.findByClientId(client);
        if (identity.isEmpty()) {
            return Outcome.refuse(
                    TabletRefusal.TABLET_IDENTITY_REQUIRED, "aucune tablette de la flotte", client, null);
        }
        TabletIdentity found = identity.get();
        if (found.isRevoked()) {
            return Outcome.refuse(TabletRefusal.TABLET_REVOKED, "tablette révoquée", client, found);
        }
        return Outcome.admitted(client, found);
    }

    static boolean grants(Collection<? extends GrantedAuthority> authorities, Role role) {
        for (GrantedAuthority authority : authorities) {
            if (role.authority().equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }
}
