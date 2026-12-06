package sn.fidju.tracking;

import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.CallingTablet;

/**
 * Route {@code getTabletReportingConfig} (tag {@code tracking} du contrat, L1-TRK-01) : configuration d'envoi des
 * positions lue par la tablette, avec le véhicule auquel elle est associée.
 *
 * <p><strong>Rôles</strong> ({@code x-roles}) : {@code DRIVER} et {@code TABLET}, deux seuls rôles admis. Avec le rôle
 * {@code TABLET}, la route est l'une des deux seules que ce rôle atteint (ADR 0040, point 5). Les contrôles d'entrée
 * (tablette identifiée, non révoquée : {@code 403 TABLET_IDENTITY_REQUIRED}, {@code 403 TABLET_REVOKED}) sont faits
 * avant par la sécurité du cœur, qui pose la tablette appelante ({@link CallingTablet}) : le véhicule vient d'elle,
 * jamais d'une donnée envoyée par l'app.
 *
 * <p>Lecture seule, sans en-tête {@code Idempotency-Key} ; rien n'est journalisé (ni véhicule, ni kilométrage).
 */
@RestController
class TabletReportingConfigController {

    /** {@code x-roles} de {@code getTabletReportingConfig}. */
    static final String ROLES = "hasAnyRole('DRIVER', 'TABLET')";

    private static final String DRIVER_AUTHORITY = "ROLE_DRIVER";

    private final TabletReportingConfigService config;

    TabletReportingConfigController(TabletReportingConfigService config) {
        this.config = config;
    }

    /** {@code getTabletReportingConfig} : 200 et le schéma {@code TabletReportingConfig}. */
    @GetMapping("/api/v1/tracking/reporting-config")
    @PreAuthorize(ROLES)
    public Map<String, Object> getTabletReportingConfig() {
        return config.read(CallingTablet.required(), isDriver());
    }

    private static boolean isDriver() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null
                && authentication.getAuthorities().stream().anyMatch(a -> DRIVER_AUTHORITY.equals(a.getAuthority()));
    }
}
