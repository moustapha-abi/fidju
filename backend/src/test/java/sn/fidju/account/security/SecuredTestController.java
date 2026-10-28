package sn.fidju.account.security;

import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes de test seulement : elles déclarent leurs rôles comme le feront les routes du contrat ({@code x-roles}).
 * Chacune renvoie les autorités retenues pour l'appelant, triées.
 */
@RestController
@RequestMapping("/api/test")
class SecuredTestController {

    /**
     * Ouverte aux sept rôles du contrat, déclarés explicitement : toute route de {@code /api} porte
     * {@code @PreAuthorize} ({@code ApiRoutesDeclareRolesTests}).
     */
    @GetMapping("/any-role")
    @PreAuthorize("hasAnyRole('PASSENGER', 'DRIVER', 'OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN', 'TABLET')")
    public List<String> anyRole(Authentication authentication) {
        return authorities(authentication);
    }

    @GetMapping("/back-office")
    @PreAuthorize("hasAnyRole('OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')")
    public List<String> backOffice(Authentication authentication) {
        return authorities(authentication);
    }

    @GetMapping("/admin")
    @PreAuthorize("hasRole('ADMIN')")
    public List<String> admin(Authentication authentication) {
        return authorities(authentication);
    }

    @GetMapping("/driver")
    @PreAuthorize("hasRole('DRIVER')")
    public List<String> driver(Authentication authentication) {
        return authorities(authentication);
    }

    @GetMapping("/tablet")
    @PreAuthorize("hasRole('TABLET')")
    public List<String> tablet(Authentication authentication) {
        return authorities(authentication);
    }

    private static List<String> authorities(Authentication authentication) {
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).sorted().toList();
    }
}
