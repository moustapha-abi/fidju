/** Entrée du menu latéral (maquette 5 de `docs/conception/maquettes.md`). */
export interface NavigationItem {
  /** Segment d'URL, sans barre oblique. */
  readonly path: string;
  /** Clé de traduction du libellé, aussi utilisée pour le titre de la page. */
  readonly labelKey: string;
}

export const NAVIGATION: readonly NavigationItem[] = [
  { path: 'flotte', labelKey: 'nav.fleet' },
  { path: 'courses', labelKey: 'nav.rides' },
  { path: 'chauffeurs-services', labelKey: 'nav.driversShifts' },
  { path: 'caisse', labelKey: 'nav.cash' },
  { path: 'vehicules-tablettes', labelKey: 'nav.vehiclesTablets' },
  { path: 'tarifs-zones', labelKey: 'nav.pricingZones' },
  { path: 'support', labelKey: 'nav.support' },
];

export const HOME_PATH = NAVIGATION[0].path;
