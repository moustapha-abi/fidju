/**
 * Module Flotte : véhicules, tablettes (L1-FLT-01).
 *
 * <p>API publique : {@link sn.fidju.fleet.FleetService} et ses types de lecture ({@link sn.fidju.fleet.Vehicle},
 * {@link sn.fidju.fleet.Tablet}) et d'écriture ; SPI {@link sn.fidju.fleet.VehicleShiftGuard}. Entités et dépôts
 * restent en visibilité package.
 *
 * <p>Ne dépend d'aucun module du domaine ({@code docs/conception/evenements-modules.md}, section 2), seulement du
 * paquet technique partagé.
 */
@ApplicationModule(displayName = "Flotte", allowedDependencies = "shared")
package sn.fidju.fleet;

import org.springframework.modulith.ApplicationModule;
