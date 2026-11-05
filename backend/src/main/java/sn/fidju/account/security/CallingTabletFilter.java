package sn.fidju.account.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import sn.fidju.account.Role;
import sn.fidju.account.security.ProblemResponses.TabletRefusal;
import sn.fidju.fleet.TabletDirectory;
import sn.fidju.fleet.TabletIdentity;
import sn.fidju.shared.CallingTablet;

/**
 * Contrôles d'entrée des jetons {@code DRIVER} et {@code TABLET} (contrat 3.2.0, section « Sécurité et rôles » ; ADR
 * 0040, points 3 et 5 ; constat C2).
 *
 * <p>Placé après l'authentification du jeton et avant le contrôle des rôles de la route ({@code x-roles}), donc avant
 * toute lecture du corps ou de la clé {@code Idempotency-Key} : ses refus ne sont jamais mémorisés. Dans cet ordre :
 *
 * <ol>
 *   <li><strong>Rôle selon le flux</strong> : jeton qui porte à la fois {@code DRIVER} et {@code TABLET}, quel que soit
 *       son client ; {@code TABLET} d'un jeton d'utilisateur ; {@code DRIVER} du jeton d'un compte de service
 *       ({@link ServiceAccountTokens}) : {@code 403 FORBIDDEN} ;
 *   <li><strong>Tablette identifiée</strong> : client émetteur ({@code azp}) qui n'est pas un client de tablette, ou
 *       client d'une tablette sans fiche dans la flotte : {@code 403 TABLET_IDENTITY_REQUIRED} ;
 *   <li><strong>Tablette non révoquée</strong> : {@code 403 TABLET_REVOKED}, y compris pour un jeton émis avant la
 *       révocation ; la fiche est relue à chaque requête, sans cache ({@link TabletDirectory}).
 * </ol>
 *
 * <p>Le rôle de la route ({@code x-roles}, point 4) est contrôlé ensuite par la configuration de sécurité, puis par
 * {@code @PreAuthorize}. Un jeton qui ne fait valoir ni {@code DRIVER} ni {@code TABLET} passe sans autre contrôle
 * (sauf s'il porte les deux rôles). Une requête admise porte la tablette appelante ({@link CallingTablet}) : les
 * routes en déduisent le véhicule et le service, jamais d'une donnée envoyée par l'app.
 *
 * <p>Journal : motif du refus, identifiant de la tablette quand il est connu, client émetteur ; jamais le jeton ni
 * aucune autre revendication.
 */
final class CallingTabletFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(CallingTabletFilter.class);

    private final TabletDirectory tablets;
    private final ServiceAccountTokens serviceAccounts;
    private final ProblemResponses problems;

    CallingTabletFilter(TabletDirectory tablets, ServiceAccountTokens serviceAccounts, ProblemResponses problems) {
        this.tablets = tablets;
        this.serviceAccounts = serviceAccounts;
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token)) {
            chain.doFilter(request, response);
            return;
        }
        Jwt jwt = token.getToken();
        String client = jwt.getClaimAsString(KeycloakRoleConverter.AUTHORIZED_PARTY_CLAIM);

        // 1. Rôle selon le flux.
        Set<String> carried = Set.copyOf(KeycloakRoleConverter.realmRoles(jwt));
        if (carried.contains(Role.DRIVER.name()) && carried.contains(Role.TABLET.name())) {
            refuse(request, response, TabletRefusal.FORBIDDEN, "jeton portant DRIVER et TABLET", client, null);
            return;
        }
        boolean driver = grants(authentication, Role.DRIVER);
        boolean tablet = grants(authentication, Role.TABLET);
        if (!driver && !tablet) {
            chain.doFilter(request, response);
            return;
        }
        boolean serviceAccount = serviceAccounts.isServiceAccountToken(jwt);
        if (tablet && !serviceAccount) {
            refuse(request, response, TabletRefusal.FORBIDDEN, "TABLET d'un jeton d'utilisateur", client, null);
            return;
        }
        if (driver && serviceAccount) {
            refuse(request, response, TabletRefusal.FORBIDDEN, "DRIVER d'un compte de service", client, null);
            return;
        }

        // 2. Tablette identifiée, 3. non révoquée : fiche relue à chaque requête.
        Optional<TabletIdentity> identity = tablets.findByClientId(client);
        if (identity.isEmpty()) {
            refuse(request, response, TabletRefusal.TABLET_IDENTITY_REQUIRED, "aucune tablette de la flotte", client,
                    null);
            return;
        }
        TabletIdentity found = identity.get();
        if (found.isRevoked()) {
            refuse(request, response, TabletRefusal.TABLET_REVOKED, "tablette révoquée", client, found);
            return;
        }

        request.setAttribute(
                CallingTablet.REQUEST_ATTRIBUTE,
                new CallingTablet(found.tabletId(), found.vehicleId(), found.associatedAt()));
        chain.doFilter(request, response);
    }

    private static boolean grants(Authentication authentication, Role role) {
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            if (role.authority().equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    private void refuse(
            HttpServletRequest request,
            HttpServletResponse response,
            TabletRefusal refusal,
            String reason,
            String client,
            TabletIdentity tablet)
            throws IOException {
        if (tablet == null) {
            LOG.warn("Jeton refusé ({}) : {}, client {}.", refusal, reason, client);
        } else {
            LOG.warn("Jeton refusé ({}) : {}, tablette {}.", refusal, reason, tablet.tabletId());
        }
        SecurityContextHolder.clearContext();
        problems.tabletRefusal(request, response, refusal);
    }
}
