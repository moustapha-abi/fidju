import { BACKOFFICE_ROLES, BackofficeRole } from '../auth/roles';

/** Entrée du menu latéral (maquette 5 de `docs/conception/maquettes.md`). */
export interface NavigationItem {
  /** Segment d'URL, sans barre oblique. */
  readonly path: string;
  /** Clé de traduction du libellé, aussi utilisée pour le titre de la page. */
  readonly labelKey: string;
  /**
   * Rôles qui voient l'entrée et ouvrent la page : rôles de lecture (`x-roles`) des opérations
   * principales de l'écran dans `docs/api/openapi.yaml`. Confort d'affichage seulement : l'API
   * refuse elle-même toute opération à un rôle non prévu.
   */
  readonly roles: readonly BackofficeRole[];
}

export const NAVIGATION: readonly NavigationItem[] = [
  // listLatestVehiclePositions, listAlerts.
  { path: 'flotte', labelKey: 'nav.fleet', roles: BACKOFFICE_ROLES },
  // listUnassignedRides, assignRideManually : l'opérateur seul (L1-DSP-02). La maquette 5 place
  // ces demandes dans « Flotte en direct » ; tant que cet écran n'existe pas, elles ont leur entrée.
  { path: 'demandes-sans-chauffeur', labelKey: 'nav.unassignedRides', roles: ['OPERATOR'] },
  // listRides : sans ADMIN.
  { path: 'courses', labelKey: 'nav.rides', roles: ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'] },
  // listShifts : sans SUPPORT. À revoir avec la liste des chauffeurs (listDrivers, lue aussi
  // par SUPPORT) quand son écran arrivera.
  {
    path: 'chauffeurs-services',
    labelKey: 'nav.driversShifts',
    roles: ['OPERATOR', 'FLEET_MANAGER', 'ADMIN'],
  },
  // listCashHandovers : gestionnaire et administrateur (ADR 0012).
  { path: 'caisse', labelKey: 'nav.cash', roles: ['FLEET_MANAGER', 'ADMIN'] },
  // listVehicles (la liste des tablettes exclut OPERATOR, voir l'écran).
  { path: 'vehicules-tablettes', labelKey: 'nav.vehiclesTablets', roles: BACKOFFICE_ROLES },
  // getCurrentFare, listZones.
  { path: 'tarifs-zones', labelKey: 'nav.pricingZones', roles: BACKOFFICE_ROLES },
  // listRefunds.
  { path: 'support', labelKey: 'nav.support', roles: ['SUPPORT', 'ADMIN'] },
];

export const HOME_PATH = NAVIGATION[0].path;
