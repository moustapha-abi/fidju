import { Routes } from '@angular/router';

import { ACCESS_DENIED_PATH, authGuard, roleGuard } from './auth/auth.guards';
import { HOME_PATH, NAVIGATION } from './layout/navigation';
import { DRIVER_DOCUMENT_ROLES } from './pages/driver-file/driver-file-format';

/** Écrans livrés ; les autres entrées du menu ouvrent la page « À venir ». */
const SCREENS: Record<string, Routes[number]['loadComponent']> = {
  flotte: () => import('./pages/live-fleet/live-fleet').then((m) => m.LiveFleet),
  'demandes-sans-chauffeur': () =>
    import('./pages/unassigned-rides/unassigned-rides').then((m) => m.UnassignedRides),
  courses: () => import('./pages/rides/rides-page').then((m) => m.RidesPage),
  'chauffeurs-services': () =>
    import('./pages/drivers-shifts/drivers-shifts').then((m) => m.DriversShifts),
  caisse: () => import('./pages/cash-handovers/cash-handovers').then((m) => m.CashHandovers),
  'vehicules-tablettes': () =>
    import('./pages/fleet-assets/fleet-assets').then((m) => m.FleetAssets),
  'tarifs-zones': () => import('./pages/pricing-zones/pricing-zones').then((m) => m.PricingZones),
  'codes-promotionnels': () => import('./pages/promo-codes/promo-codes').then((m) => m.PromoCodes),
  'reglages-attribution': () =>
    import('./pages/dispatch-settings/dispatch-settings').then((m) => m.DispatchSettingsPage),
  'parametres-paiement': () =>
    import('./pages/payment-settings/payment-settings').then((m) => m.PaymentSettingsPage),
  'parametres-escalade': () =>
    import('./pages/safety-settings/safety-settings').then((m) => m.SafetySettingsPage),
  'parametres-suivi': () =>
    import('./pages/tracking-settings/tracking-settings').then((m) => m.TrackingSettingsPage),
  'parametres-chauffeurs': () =>
    import('./pages/driver-settings/driver-settings').then((m) => m.DriverSettingsPage),
  comptes: () => import('./pages/accounts/accounts').then((m) => m.Accounts),
  support: () =>
    import('./pages/account-deletions/account-deletions').then((m) => m.AccountDeletions),
};

/** Écrans qui disent eux-mêmes leur refus aux autres rôles du back-office (L1-ACC-03). */
const PAGES_WITH_OWN_REFUSAL: ReadonlySet<string> = new Set(['support']);

const comingSoon: Routes[number]['loadComponent'] = () =>
  import('./pages/coming-soon/coming-soon').then((m) => m.ComingSoon);

export const routes: Routes = [
  {
    // Toutes les pages exigent une session.
    path: '',
    canActivate: [authGuard],
    children: [
      { path: '', pathMatch: 'full', redirectTo: HOME_PATH },
      ...NAVIGATION.map((item) => ({
        path: item.path,
        title: item.labelKey,
        data: {
          titleKey: item.labelKey,
          roles: item.roles,
          refusedByPage: PAGES_WITH_OWN_REFUSAL.has(item.path),
        },
        canActivate: [roleGuard],
        loadComponent: SCREENS[item.path] ?? comingSoon,
      })),
      {
        // Dossier d'un chauffeur (L1-DRV-03), ouvert depuis la liste des chauffeurs.
        path: 'chauffeurs-services/:driverId/dossier',
        title: 'bo.dc.titreSansNom',
        data: { titleKey: 'bo.dc.titreSansNom', roles: DRIVER_DOCUMENT_ROLES },
        canActivate: [roleGuard],
        loadComponent: () => import('./pages/driver-file/driver-file').then((m) => m.DriverFile),
      },
      {
        path: ACCESS_DENIED_PATH,
        title: 'accessDenied.title',
        loadComponent: () =>
          import('./pages/access-denied/access-denied').then((m) => m.AccessDenied),
      },
      { path: '**', redirectTo: HOME_PATH },
    ],
  },
];
