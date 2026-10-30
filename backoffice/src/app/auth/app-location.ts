import { DOCUMENT } from '@angular/common';
import { inject, InjectionToken } from '@angular/core';

/**
 * Adresse de la page (origine, paramètres) et navigation hors de l'application. Jeton injectable
 * pour que les tests simulent la recette ou le poste de développement sans toucher à
 * `window.location`.
 */
export type AppLocation = Pick<Location, 'origin' | 'search' | 'assign'>;

export const APP_LOCATION = new InjectionToken<AppLocation>('APP_LOCATION', {
  providedIn: 'root',
  factory: () => inject(DOCUMENT).location,
});
