/**
 * Module Flotte : véhicules, tablettes (L1-FLT-01) ; plans d'entretien (L1-FLT-02, partie 1).
 *
 * <p>API publique : {@link sn.fidju.fleet.FleetService} et ses types de lecture ({@link sn.fidju.fleet.Vehicle},
 * {@link sn.fidju.fleet.Tablet}, {@link sn.fidju.fleet.FleetPage}) et d'écriture ;
 * {@link sn.fidju.fleet.MaintenancePlanService} et ses types ({@link sn.fidju.fleet.MaintenancePlan},
 * {@link sn.fidju.fleet.MaintenanceDueStatus}, {@link sn.fidju.fleet.NewMaintenancePlan},
 * {@link sn.fidju.fleet.MaintenancePlanChanges}) ; SPI {@link sn.fidju.fleet.VehicleShiftGuard}. Entités, dépôts, règles
 * de calcul de l'échéance et contrôleurs des routes {@code /api/v1/vehicles}, {@code /api/v1/tablets} et
 * {@code /api/v1/maintenance-plans} restent en visibilité package.
 *
 * <p>Ne dépend d'aucun module du domaine ({@code docs/conception/evenements-modules.md}, section 2), seulement du
 * paquet technique partagé (identifiants, horloge, fuseau métier).
 */
@ApplicationModule(displayName = "Flotte", allowedDependencies = "shared")
package sn.fidju.fleet;

import org.springframework.modulith.ApplicationModule;
