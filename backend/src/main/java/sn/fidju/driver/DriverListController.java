package sn.fidju.driver;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.driver.DriverListViews.DriverPage;

/**
 * {@code listDrivers} (tag {@code driver} du contrat, L1-DSP-02, partie 2a) : chauffeurs avec leur disponibilité et
 * leur véhicule, triés par nom. Rôles ({@code x-roles}) : {@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT},
 * {@code ADMIN} ; les autres rôles sont refusés par le filtre de sécurité avant toute lecture des paramètres, puis par
 * {@code @PreAuthorize}. La note moyenne n'est écrite que pour {@code FLEET_MANAGER} et {@code ADMIN} (ADR 0033).
 * Les erreurs sont rendues par {@link DriverProblemHandler}.
 */
@RestController
class DriverListController {

    /** {@code x-roles} de {@code listDrivers}. */
    static final String LIST_ROLES = "hasAnyRole('OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')";

    private final DriverListService drivers;

    DriverListController(DriverListService drivers) {
        this.drivers = drivers;
    }

    /** {@code listDrivers} : 200 et une page de chauffeurs (schéma {@code DriverPage}). */
    @GetMapping("/api/v1/drivers")
    @PreAuthorize(LIST_ROLES)
    public DriverPage listDrivers(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "availability", required = false) DriverAvailabilityStatus availability) {
        boolean withRating = DriverListRules.showsRating(DriverActor.currentAuthorities());
        return drivers.list(availability, cursor, limit, withRating);
    }
}
