package sn.fidju.account.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import sn.fidju.fleet.TabletIdentity;
import sn.fidju.shared.CallingTablet;

/**
 * Contrôles d'entrée des jetons {@code DRIVER} et {@code TABLET} (contrat 3.2.0, section « Sécurité et rôles » ; ADR
 * 0040, points 3 et 5 ; constat C2).
 *
 * <p>Les contrôles eux-mêmes sont ceux de {@link TabletEntryControls}, partagés avec la connexion STOMP.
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
 *       révocation ; la fiche est relue à chaque requête, sans cache ({@link sn.fidju.fleet.TabletDirectory}).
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

    private final TabletEntryControls controls;
    private final ProblemResponses problems;

    CallingTabletFilter(TabletEntryControls controls, ProblemResponses problems) {
        this.controls = controls;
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
        TabletEntryControls.Outcome outcome = controls.check(token.getToken(), authentication.getAuthorities());
        if (outcome.refused()) {
            refuse(request, response, outcome);
            return;
        }
        TabletIdentity found = outcome.tablet();
        if (found != null) {
            request.setAttribute(
                    CallingTablet.REQUEST_ATTRIBUTE,
                    new CallingTablet(found.tabletId(), found.vehicleId(), found.associatedAt()));
        }
        chain.doFilter(request, response);
    }

    private void refuse(HttpServletRequest request, HttpServletResponse response, TabletEntryControls.Outcome outcome)
            throws IOException {
        if (outcome.tablet() == null) {
            LOG.warn("Jeton refusé ({}) : {}, client {}.", outcome.refusal(), outcome.reason(), outcome.client());
        } else {
            LOG.warn("Jeton refusé ({}) : {}, tablette {}.", outcome.refusal(), outcome.reason(),
                    outcome.tablet().tabletId());
        }
        SecurityContextHolder.clearContext();
        problems.tabletRefusal(request, response, outcome.refusal());
    }
}
