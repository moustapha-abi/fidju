/**
 * Module Flotte : véhicules, tablettes (L1-FLT-01) ; plans d'entretien, entretiens réalisés et historique d'entretien,
 * relevés de kilométrage et leur correction, réévaluation des échéances d'entretien (L1-FLT-02, parties 1, 3, 5a et
 * 6a).
 *
 * <p>API publique : {@link sn.fidju.fleet.FleetService} et ses types de lecture ({@link sn.fidju.fleet.Vehicle},
 * {@link sn.fidju.fleet.Tablet}, {@link sn.fidju.fleet.FleetPage}) et d'écriture ; tablette d'un client émetteur de jeton
 * {@link sn.fidju.fleet.TabletDirectory} et son type {@link sn.fidju.fleet.TabletIdentity} (ADR 0040, point 3 ; lus par
 * la sécurité du module Comptes à chaque requête {@code DRIVER} ou {@code TABLET}) ;
 * {@link sn.fidju.fleet.MaintenancePlanService} et ses types ({@link sn.fidju.fleet.MaintenancePlan},
 * {@link sn.fidju.fleet.MaintenanceDueStatus}, {@link sn.fidju.fleet.NewMaintenancePlan},
 * {@link sn.fidju.fleet.MaintenancePlanChanges}), dont la lecture groupée des libellés de plans
 * ({@code planLabels}, pour {@code Alert.maintenancePlanLabel} du module {@code tracking}, contrat 3.6.0) ; {@link sn.fidju.fleet.MaintenanceRecordService} et ses types
 * ({@link sn.fidju.fleet.MaintenanceRecord}, {@link sn.fidju.fleet.NewMaintenanceRecord}) ;
 * {@link sn.fidju.fleet.OdometerReadingService} et ses types ({@link sn.fidju.fleet.OdometerReading},
 * {@link sn.fidju.fleet.OdometerReadingSource}, {@link sn.fidju.fleet.OdometerReadingStatus},
 * {@link sn.fidju.fleet.OdometerReadingCorrection}, {@link sn.fidju.fleet.NewOdometerReading}), dont les relevés de prise
 * et de fin de service appelés par le module {@code driver} ; SPI {@link sn.fidju.fleet.VehicleShiftGuard} et
 * {@link sn.fidju.fleet.ShiftOdometerCorrections}. Événements publiés : {@link sn.fidju.fleet.TabletAssociationChanged} (association ou dissociation effective d'une tablette, consommé par {@code account} pour fermer ses sessions STOMP, le véhicule d'une session étant fixé au {@code CONNECT}), {@link sn.fidju.fleet.TabletRevoked} (révocation d'une tablette, consommé par {@code account} pour fermer ses sessions STOMP, L1-ACC, #349) et {@link sn.fidju.fleet.MaintenanceDueChanged}
 * (réévaluation d'une échéance d'entretien, consommé par {@code tracking} pour l'alerte {@code MAINTENANCE_DUE} ;
 * L1-FLT-02, partie 6a). Entités, dépôts, règles de calcul de l'échéance, registre des relevés
 * et contrôleurs des routes {@code /api/v1/vehicles} (relevés de kilométrage compris), {@code /api/v1/tablets},
 * {@code /api/v1/maintenance-plans} et {@code /api/v1/maintenance-records} restent en visibilité package.
 *
 * <p>Ne dépend d'aucun module du domaine ({@code docs/conception/evenements-modules.md}, section 2), seulement du
 * paquet technique partagé (identifiants, horloge, fuseau métier).
 */
@ApplicationModule(displayName = "Flotte", allowedDependencies = "shared")
package sn.fidju.fleet;

import org.springframework.modulith.ApplicationModule;
