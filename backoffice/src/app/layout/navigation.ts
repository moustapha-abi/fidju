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
  // ces demandes dans « Flotte en direct » ; tant que cet écran ne les montre pas, elles ont leur
  // entrée.
  { path: 'demandes-sans-chauffeur', labelKey: 'nav.unassignedRides', roles: ['OPERATOR'] },
  // listRides : sans ADMIN.
  { path: 'courses', labelKey: 'nav.rides', roles: ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'] },
  // listShifts : sans SUPPORT. SUPPORT exclu volontairement de « Chauffeurs et services » au
  // lot 1 (pas de besoin démontré), bien que listDrivers lui soit ouverte : question posée au
  // product owner titulaire.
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
  // listPromoCodes et les autres routes des codes promotionnels : l'administrateur seul
  // (L1-PRC-02).
  { path: 'codes-promotionnels', labelKey: 'nav.promoCodes', roles: ['ADMIN'] },
  // getDispatchSettings : OPERATOR et ADMIN ; updateDispatchSettings : ADMIN seul (L1-DSP-01,
  // partie 3). Hors de la maquette 5 : entrée propre.
  {
    path: 'reglages-attribution',
    labelKey: 'nav.dispatchSettings',
    roles: ['OPERATOR', 'ADMIN'],
  },
  // getPaymentSettings : OPERATOR, FLEET_MANAGER, SUPPORT et ADMIN ; updatePaymentSettings : ADMIN
  // seul (L1-PAY-02). Hors de la maquette 5 : entrée propre.
  { path: 'parametres-paiement', labelKey: 'nav.paymentSettings', roles: BACKOFFICE_ROLES },
  // getSafetySettings : OPERATOR et ADMIN, numéros d'astreinte en clair (décision du product owner
  // titulaire, issue #291) ; updateSafetySettings : ADMIN seul (L1-SAF-01, partie 3b). L'opérateur
  // voit l'écran en lecture seule.
  {
    path: 'parametres-escalade',
    labelKey: 'nav.safetySettings',
    roles: ['OPERATOR', 'ADMIN'],
  },
  // getTrackingSettings : FLEET_MANAGER et ADMIN ; updateTrackingSettings : ADMIN seul (L1-TRK-01).
  // Le gestionnaire de flotte voit l'écran en lecture seule.
  {
    path: 'parametres-suivi',
    labelKey: 'nav.trackingSettings',
    roles: ['FLEET_MANAGER', 'ADMIN'],
  },
  // getDriverSettings : FLEET_MANAGER et ADMIN ; updateDriverSettings : ADMIN seul (L1-DRV-04).
  // Le gestionnaire de flotte voit l'écran en lecture seule.
  {
    path: 'parametres-chauffeurs',
    labelKey: 'nav.driverSettings',
    roles: ['FLEET_MANAGER', 'ADMIN'],
  },
  // listAccountDeletionRequests, lookUpPassengerAccount, createAccountDeletionRequest (L1-ACC-03) ;
  // listRefunds pour la suite de l'écran.
  { path: 'support', labelKey: 'nav.support', roles: ['SUPPORT', 'ADMIN'] },
  // listUsers, getUser : l'administrateur seul (L1-ACC-02, partie 2b). Hors de la maquette 5 :
  // l'annuaire couvre les chauffeurs et les comptes du back-office, et n'est ouvert qu'à ADMIN,
  // d'où une entrée propre en fin de menu plutôt qu'un bloc de « Chauffeurs et services ».
  { path: 'comptes', labelKey: 'nav.accounts', roles: ['ADMIN'] },
];

export const HOME_PATH = NAVIGATION[0].path;
